// The Cocoa window of scalaui's Cosmopolitan builds on Intel Macs.
//
// A Cosmopolitan program cannot load AppKit on an Intel Mac: it runs as a static executable (no dyld), and it keeps its
// thread pointer in the %gs base, where libSystem keeps its own. So scalaui (MacHelperWindow.scala) starts this small
// native program instead, which owns the NSWindow: the app renders in software and sends the changed pixels over the
// helper's stdin; input and window events come back over its stdout. It also serves the clipboard and the file dialogs.
//
// Built for x86_64 by tools/mac_helper/build.sh into modules/window/src/main/resources/scalaui/mac-helper-x86_64, which
// scalaui extracts to the temporary directory and runs. System frameworks only.
//
// Wire format, both directions: frames of [u32 length][u8 type][payload], little-endian; the length counts the type
// byte and the payload. Payload fields: i32, f64, and str/blob as [u32 length][bytes]. The message types are the
// constants below and in MacHelperWindow.scala; keep both in sync.
#import <Cocoa/Cocoa.h>
#import <QuartzCore/QuartzCore.h>
#import <IOSurface/IOSurface.h>
#include <fcntl.h>
#include <pthread.h>
#include <sys/mman.h>
#include <unistd.h>

enum { C_CREATE = 1, C_PRESENT, C_TITLE, C_CURSOR, C_IME, C_MINSIZE, C_RESIZABLE, C_FULLSCREEN, C_MINIMIZED, C_ONTOP,
       C_VISIBLE, C_FOCUS, C_ATTENTION, C_POSITION, C_ICON, C_CLIP_GET, C_CLIP_SET, C_DIALOG, C_CLOSE, C_MENUBAR,
       C_TRAY, C_TRAY_REMOVE, C_ACCESS, C_SHM, C_PRESENT_SHM };
enum { E_READY = 1, E_MOUSE, E_SCROLL, E_KEYDOWN, E_KEYUP, E_TEXT, E_COMPOSE, E_RESIZE, E_FOCUS, E_THEME, E_CLOSE,
       E_DROP, E_MOVED, E_REPLY, E_MENU, E_ACCESS_PRESS, E_ACCESS_SELECT, E_PRESENTED };

// ---- output (main thread only) ----
static NSMutableData *msg(uint8_t type) { NSMutableData *d = [NSMutableData dataWithLength:4]; [d appendBytes:&type length:1]; return d; }
static void putI(NSMutableData *d, int32_t v) { [d appendBytes:&v length:4]; }
static void putF(NSMutableData *d, double v) { [d appendBytes:&v length:8]; }
static void putB(NSMutableData *d, const void *p, uint32_t n) { [d appendBytes:&n length:4]; if (n) [d appendBytes:p length:n]; }
static void putS(NSMutableData *d, NSString *s) { const char *u = s ? s.UTF8String : ""; if (!u) u = ""; putB(d, u, (uint32_t)strlen(u)); }
static void emit(NSMutableData *d) {
    uint32_t n = (uint32_t)d.length - 4; memcpy(d.mutableBytes, &n, 4);
    const uint8_t *p = d.bytes; size_t left = d.length;
    while (left > 0) {
        ssize_t w = write(1, p, left);
        if (w <= 0) exit(0); // the app is gone
        p += w; left -= (size_t)w;
    }
}

// ---- input ----
typedef struct { const uint8_t *p, *end; } Rd;
static int32_t getI(Rd *r) { int32_t v = 0; if (r->end - r->p >= 4) { memcpy(&v, r->p, 4); r->p += 4; } return v; }
static double getF(Rd *r) { double v = 0; if (r->end - r->p >= 8) { memcpy(&v, r->p, 8); r->p += 8; } return v; }
static NSData *getB(Rd *r) {
    uint32_t n = (uint32_t)getI(r);
    if ((size_t)(r->end - r->p) < n) n = (uint32_t)(r->end - r->p);
    NSData *d = [NSData dataWithBytes:r->p length:n]; r->p += n; return d;
}
static NSString *getS(Rd *r) { return [[NSString alloc] initWithData:getB(r) encoding:NSUTF8StringEncoding] ?: @""; }

static int32_t modsOf(NSEventModifierFlags f) {
    return ((f & NSEventModifierFlagShift) ? 1 : 0) | ((f & NSEventModifierFlagControl) ? 2 : 0) |
           ((f & NSEventModifierFlagOption) ? 4 : 0) | ((f & NSEventModifierFlagCommand) ? 8 : 0);
}
static int32_t isDark(void) {
    if (@available(macOS 10.14, *)) {
        NSAppearanceName n = [NSApp.effectiveAppearance bestMatchFromAppearancesWithNames:@[NSAppearanceNameAqua, NSAppearanceNameDarkAqua]];
        return [n isEqualToString:NSAppearanceNameDarkAqua];
    }
    return 0;
}

@interface ScView : NSView <NSTextInputClient, NSWindowDelegate>
@end

// ---- accessibility: a flat list of elements published as the view's children (mirrors scalaui_objc.c) ----
@interface ScAccess : NSAccessibilityElement
@property (nonatomic) NSInteger index, selLoc, selLen;
@end
@implementation ScAccess
- (NSString *)text { id v = self.accessibilityValue; return [v isKindOfClass:[NSString class]] ? v : @""; }
- (NSRange)clamp:(NSRange)r {
    NSUInteger n = self.text.length;
    if (r.location > n) r.location = n;
    if (r.location + r.length > n) r.length = n - r.location;
    return r;
}
- (BOOL)accessibilityPerformPress { NSMutableData *d = msg(E_ACCESS_PRESS); putI(d, (int32_t)self.index); emit(d); return YES; }
- (NSInteger)accessibilityNumberOfCharacters { return (NSInteger)self.text.length; }
- (NSRange)accessibilitySelectedTextRange { return [self clamp:NSMakeRange((NSUInteger)self.selLoc, (NSUInteger)self.selLen)]; }
- (NSRange)accessibilityVisibleCharacterRange { return NSMakeRange(0, self.text.length); }
- (NSString *)accessibilityStringForRange:(NSRange)r { return [self.text substringWithRange:[self clamp:r]]; }
- (NSString *)accessibilitySelectedText { return [self accessibilityStringForRange:self.accessibilitySelectedTextRange]; }
- (NSRange)accessibilityRangeForIndex:(NSInteger)i {
    NSString *t = self.text;
    if (i < 0 || (NSUInteger)i >= t.length) return NSMakeRange(t.length, 0);
    return [t rangeOfComposedCharacterSequenceAtIndex:(NSUInteger)i];
}
- (NSInteger)accessibilityLineForIndex:(NSInteger)i {
    NSString *t = self.text; NSInteger line = 0;
    for (NSUInteger k = 0; k < t.length && (NSInteger)k < i; k++) if ([t characterAtIndex:k] == '\n') line++;
    return line;
}
- (NSRange)accessibilityRangeForLine:(NSInteger)line {
    NSString *t = self.text; NSUInteger n = t.length, start = 0; NSInteger cur = 0;
    for (NSUInteger k = 0; k <= n; k++) {
        BOOL end = k == n;
        if (end || [t characterAtIndex:k] == '\n') {
            if (cur == line) return NSMakeRange(start, (end ? k : k + 1) - start);
            cur++; start = k + 1;
        }
    }
    return NSMakeRange(n, 0);
}
- (void)setAccessibilitySelectedTextRange:(NSRange)r {
    NSMutableData *d = msg(E_ACCESS_SELECT); putI(d, (int32_t)self.index); putI(d, (int32_t)r.location); putI(d, (int32_t)r.length); emit(d);
}
@end

static NSWindow *window;
static ScView *view;

typedef struct { int x0, y0, x1, y1; } Box; // empty when x0 >= x1
static Box boxUnion(Box a, Box b) {
    if (a.x0 >= a.x1) return b;
    if (b.x0 >= b.x1) return a;
    return (Box){ MIN(a.x0, b.x0), MIN(a.y0, b.y0), MAX(a.x1, b.x1), MAX(a.y1, b.y1) };
}

@implementation ScView {
    // the whole frame: our own copy (frames sent through the pipe) or the memory shared with the app (C_SHM)
    uint8_t *fb; int fbW, fbH; BOOL fbShared; size_t fbMapped;
    // what the layer shows: two IOSurfaces, one being composited while the other is updated; `stale` is the part of
    // each that is older than `fb`
    IOSurfaceRef surf[2]; Box stale[2]; int front;
    NSString *marked;
    NSRect imeRect;
    NSCursor *cursor; BOOL hidden;
    NSTrackingArea *tracking;
    int32_t lastTheme;
    NSArray *access;
}
- (BOOL)isFlipped { return YES; }
- (BOOL)acceptsFirstResponder { return YES; }
- (BOOL)acceptsFirstMouse:(NSEvent *)e { return YES; }
- (BOOL)wantsUpdateLayer { return YES; }
- (void)updateTrackingAreas {
    if (tracking) [self removeTrackingArea:tracking];
    tracking = [[NSTrackingArea alloc] initWithRect:NSZeroRect
        options:NSTrackingMouseMoved | NSTrackingActiveAlways | NSTrackingInVisibleRect owner:self userInfo:nil];
    [self addTrackingArea:tracking];
    [super updateTrackingAreas];
}

// ---- frames ----
- (void)dropFrame {
    if (fbShared) munmap(fb, fbMapped); else free(fb);
    fb = NULL; fbW = fbH = 0; fbShared = NO; fbMapped = 0;
}
/** Maps the frame memory the app shares (a file it created and removes once we reply). */
- (BOOL)shareFile:(NSString *)path w:(int)pw h:(int)ph {
    size_t size = (size_t)pw * ph * 4;
    int fd = open(path.fileSystemRepresentation, O_RDWR);
    if (fd < 0) return NO;
    void *p = mmap(NULL, size, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
    close(fd);
    if (p == MAP_FAILED) return NO;
    [self dropFrame];
    fb = p; fbW = pw; fbH = ph; fbShared = YES; fbMapped = size;
    return YES;
}
- (void)presentW:(int)pw h:(int)ph x:(int)x y:(int)y w:(int)w h:(int)h rows:(const uint8_t *)src {
    if (pw <= 0 || ph <= 0) return;
    if (pw != fbW || ph != fbH || (src && fbShared)) {
        if (!src) return; // a shared frame of another size than the one mapped: the app sends C_SHM first
        [self dropFrame]; fb = calloc((size_t)pw * ph, 4); fbW = pw; fbH = ph; // a frame through the pipe: our own copy
    }
    if (x < 0 || y < 0 || w < 0 || h < 0 || x + w > pw || y + h > ph) return;
    if (src) for (int r = 0; r < h; r++) memcpy(fb + ((size_t)(y + r) * pw + x) * 4, src + (size_t)r * w * 4, (size_t)w * 4);
    [self showBox:(Box){ x, y, x + w, y + h }];
}
/** Brings the back surface up to date with `fb` (what changed since it was shown, plus `box`) and shows it. Only those
  * rows are copied, so a small change costs little however large the window. */
- (void)showBox:(Box)box {
    for (int i = 0; i < 2; i++) {
        if (surf[i] && ((int)IOSurfaceGetWidth(surf[i]) != fbW || (int)IOSurfaceGetHeight(surf[i]) != fbH)) { CFRelease(surf[i]); surf[i] = NULL; }
        if (!surf[i]) {
            surf[i] = IOSurfaceCreate((__bridge CFDictionaryRef)@{
                (id)kIOSurfaceWidth: @(fbW), (id)kIOSurfaceHeight: @(fbH), (id)kIOSurfaceBytesPerElement: @4,
                (id)kIOSurfacePixelFormat: @((uint32_t)'BGRA') });
            if (!surf[i]) return;
            stale[i] = (Box){ 0, 0, fbW, fbH };
        }
        stale[i] = boxUnion(stale[i], box);
    }
    int back = front ^ 1;
    IOSurfaceRef s = surf[back]; Box b = stale[back];
    IOSurfaceLock(s, 0, NULL);
    uint8_t *dst = IOSurfaceGetBaseAddress(s); size_t stride = IOSurfaceGetBytesPerRow(s);
    for (int y = b.y0; y < b.y1; y++) {
        const uint32_t *in = (const uint32_t *)(fb + ((size_t)y * fbW + b.x0) * 4);
        uint32_t *out = (uint32_t *)(dst + (size_t)y * stride) + b.x0;
        for (int x = b.x0; x < b.x1; x++) { uint32_t p = *in++; *out++ = (p & 0xff00ff00u) | (p & 0xffu) << 16 | (p >> 16 & 0xffu); } // RGBA -> BGRA
    }
    IOSurfaceUnlock(s, 0, NULL);
    stale[back] = (Box){ 0, 0, 0, 0 };
    front = back;
    [CATransaction begin];
    [CATransaction setDisableActions:YES];
    self.layer.contentsScale = window.backingScaleFactor;
    self.layer.contents = (__bridge id)s;
    [CATransaction commit];
    // debugging aid: SCALAUI_HELPER_DUMP=<file.png> writes every frame the app presents, as the layer shows it
    const char *dump = getenv("SCALAUI_HELPER_DUMP");
    if (dump) {
        IOSurfaceLock(s, kIOSurfaceLockReadOnly, NULL);
        CGColorSpaceRef cs = CGColorSpaceCreateDeviceRGB();
        CGContextRef cg = CGBitmapContextCreate(IOSurfaceGetBaseAddress(s), fbW, fbH, 8, IOSurfaceGetBytesPerRow(s), cs,
            (CGBitmapInfo)kCGImageAlphaPremultipliedFirst | kCGBitmapByteOrder32Little);
        CGImageRef img = CGBitmapContextCreateImage(cg);
        IOSurfaceUnlock(s, kIOSurfaceLockReadOnly, NULL);
        NSBitmapImageRep *rep = [[NSBitmapImageRep alloc] initWithCGImage:img];
        [[rep representationUsingType:NSBitmapImageFileTypePNG properties:@{}] writeToFile:@(dump) atomically:YES];
        CGImageRelease(img); CGContextRelease(cg); CGColorSpaceRelease(cs);
    }
}

// ---- mouse ----
- (void)mouse:(NSEvent *)e kind:(int)kind button:(int)b {
    NSPoint p = [self convertPoint:e.locationInWindow fromView:nil];
    NSMutableData *d = msg(E_MOUSE); putI(d, kind); putI(d, b); putF(d, p.x); putF(d, p.y); putI(d, modsOf(e.modifierFlags)); emit(d);
}
- (void)mouseDown:(NSEvent *)e { [self mouse:e kind:1 button:0]; }
- (void)mouseUp:(NSEvent *)e { [self mouse:e kind:2 button:0]; }
- (void)rightMouseDown:(NSEvent *)e { [self mouse:e kind:1 button:1]; }
- (void)rightMouseUp:(NSEvent *)e { [self mouse:e kind:2 button:1]; }
- (void)otherMouseDown:(NSEvent *)e { [self mouse:e kind:1 button:2]; }
- (void)otherMouseUp:(NSEvent *)e { [self mouse:e kind:2 button:2]; }
- (void)mouseMoved:(NSEvent *)e { [self mouse:e kind:3 button:0]; }
- (void)mouseDragged:(NSEvent *)e { [self mouse:e kind:3 button:0]; }
- (void)rightMouseDragged:(NSEvent *)e { [self mouse:e kind:3 button:0]; }
- (void)otherMouseDragged:(NSEvent *)e { [self mouse:e kind:3 button:0]; }
- (void)scrollWheel:(NSEvent *)e { NSMutableData *d = msg(E_SCROLL); putF(d, e.scrollingDeltaX); putF(d, e.scrollingDeltaY); emit(d); }

// ---- keyboard (mirrors CocoaWindow.translate) ----
- (void)keyDown:(NSEvent *)e {
    int32_t mods = modsOf(e.modifierFlags);
    BOOL shortcut = (mods & (2 | 8)) != 0;
    if (shortcut || !marked) {
        NSMutableData *d = msg(E_KEYDOWN); putI(d, e.keyCode); putI(d, mods); putI(d, e.isARepeat); putS(d, e.charactersIgnoringModifiers); emit(d);
    }
    if (!shortcut) [self interpretKeyEvents:@[e]];
}
- (void)keyUp:(NSEvent *)e { NSMutableData *d = msg(E_KEYUP); putI(d, e.keyCode); putI(d, modsOf(e.modifierFlags)); emit(d); }
- (void)doCommandBySelector:(SEL)s {}
static NSString *plain(id s) { return [s isKindOfClass:[NSAttributedString class]] ? [s string] : s; }
- (void)insertText:(id)s replacementRange:(NSRange)r {
    if (marked) { marked = nil; NSMutableData *c = msg(E_COMPOSE); putS(c, @""); putI(c, 0); putI(c, 0); emit(c); }
    NSMutableData *d = msg(E_TEXT); putS(d, plain(s)); emit(d);
}
- (void)setMarkedText:(id)s selectedRange:(NSRange)sel replacementRange:(NSRange)r {
    NSString *t = plain(s);
    marked = t.length ? t : nil;
    NSMutableData *d = msg(E_COMPOSE); putS(d, t); putI(d, (int32_t)sel.location); putI(d, (int32_t)sel.length); emit(d);
}
- (void)unmarkText { if (marked) { marked = nil; NSMutableData *d = msg(E_COMPOSE); putS(d, @""); putI(d, 0); putI(d, 0); emit(d); } }
- (BOOL)hasMarkedText { return marked != nil; }
- (NSRange)markedRange { return marked ? NSMakeRange(0, marked.length) : NSMakeRange(NSNotFound, 0); }
- (NSRange)selectedRange { return NSMakeRange(0, 0); }
- (NSAttributedString *)attributedSubstringForProposedRange:(NSRange)r actualRange:(NSRangePointer)a { return nil; }
- (NSArray<NSAttributedStringKey> *)validAttributesForMarkedText { return @[]; }
- (NSUInteger)characterIndexForPoint:(NSPoint)p { return NSNotFound; }
- (NSRect)firstRectForCharacterRange:(NSRange)r actualRange:(NSRangePointer)a {
    return [window convertRectToScreen:[self convertRect:imeRect toView:nil]];
}
- (void)setImeRect:(NSRect)r { imeRect = r; }

// ---- cursor ----
- (void)setCursorIcon:(int)i {
    NSCursor *c = nil;
    switch (i) {
        case 1: c = NSCursor.pointingHandCursor; break;
        case 2: c = NSCursor.IBeamCursor; break;
        case 3: c = NSCursor.crosshairCursor; break;
        case 4: c = NSCursor.openHandCursor; break;
        case 5: c = NSCursor.closedHandCursor; break;
        case 6: c = NSCursor.resizeLeftRightCursor; break;
        case 7: c = NSCursor.resizeUpDownCursor; break;
        case 8: c = NSCursor.operationNotAllowedCursor; break;
        default: c = nil;
    }
    BOOL hide = i == 9;
    if (hide != hidden) { hidden = hide; if (hide) [NSCursor hide]; else [NSCursor unhide]; }
    cursor = c;
    [window invalidateCursorRectsForView:self];
}
- (void)resetCursorRects { if (cursor) [self addCursorRect:self.bounds cursor:cursor]; }

// ---- file drops ----
- (NSString *)paths:(id<NSDraggingInfo>)info {
    NSArray *urls = [info.draggingPasteboard readObjectsForClasses:@[[NSURL class]] options:@{NSPasteboardURLReadingFileURLsOnlyKey: @YES}];
    NSMutableArray *ps = [NSMutableArray array];
    for (NSURL *u in urls) if (u.path) [ps addObject:u.path];
    return [ps componentsJoinedByString:@"\n"];
}
- (void)drop:(int)kind info:(id<NSDraggingInfo>)info {
    NSPoint p = info ? [self convertPoint:info.draggingLocation fromView:nil] : NSZeroPoint;
    NSMutableData *d = msg(E_DROP); putI(d, kind); putF(d, p.x); putF(d, p.y); putS(d, info ? [self paths:info] : @""); emit(d);
}
- (NSDragOperation)draggingEntered:(id<NSDraggingInfo>)i { [self drop:1 info:i]; return NSDragOperationCopy; }
- (NSDragOperation)draggingUpdated:(id<NSDraggingInfo>)i { [self drop:1 info:i]; return NSDragOperationCopy; }
- (void)draggingExited:(id<NSDraggingInfo>)i { [self drop:2 info:nil]; }
- (BOOL)performDragOperation:(id<NSDraggingInfo>)i { [self drop:3 info:i]; return YES; }

// ---- window state ----
- (void)sendSize {
    NSMutableData *d = msg(E_RESIZE); putF(d, self.bounds.size.width); putF(d, self.bounds.size.height); putF(d, window.backingScaleFactor); emit(d);
}
- (void)sendFrame {
    NSRect f = window.frame; NSRect screen = (window.screen ?: NSScreen.mainScreen).frame;
    NSMutableData *d = msg(E_MOVED); putF(d, f.origin.x); putF(d, NSMaxY(screen) - NSMaxY(f));
    putI(d, (window.styleMask & NSWindowStyleMaskFullScreen) != 0); emit(d);
}
- (void)viewDidChangeBackingProperties { [self sendSize]; }
- (void)windowDidResize:(NSNotification *)n { [self sendSize]; [self sendFrame]; }
- (void)windowDidMove:(NSNotification *)n { [self sendFrame]; }
- (void)windowDidEnterFullScreen:(NSNotification *)n { [self sendFrame]; }
- (void)windowDidExitFullScreen:(NSNotification *)n { [self sendFrame]; }
- (void)windowDidBecomeKey:(NSNotification *)n { NSMutableData *d = msg(E_FOCUS); putI(d, 1); emit(d); }
- (void)windowDidResignKey:(NSNotification *)n { NSMutableData *d = msg(E_FOCUS); putI(d, 0); emit(d); }
- (BOOL)windowShouldClose:(NSWindow *)w { emit(msg(E_CLOSE)); return NO; } // the app decides
- (void)themeChanged:(NSNotification *)n {
    dispatch_async(dispatch_get_main_queue(), ^{
        int32_t t = isDark();
        if (t != self->lastTheme) { self->lastTheme = t; NSMutableData *d = msg(E_THEME); putI(d, t); emit(d); }
    });
}
- (void)quit:(id)sender { emit(msg(E_CLOSE)); }
- (void)menuAction:(NSMenuItem *)sender { NSMutableData *d = msg(E_MENU); putI(d, (int32_t)sender.tag); emit(d); }

// ---- accessibility ----
- (BOOL)isAccessibilityElement { return NO; }
- (NSAccessibilityRole)accessibilityRole { return NSAccessibilityGroupRole; }
- (NSArray *)accessibilityChildren { return access ?: @[]; }
// per node: role, label, value, x, y, w, h (points, top-left origin), flags (bit0 focused, bit1 disabled, bit2 has
// checked, bit3 checked), text kind (0 none, 1 single line, 2 multi line), selection start, end; then the change
// notifications: count, then (index, kind: 0 value changed, 1 selection changed)
- (void)setAccess:(Rd *)r {
    int32_t n = getI(r);
    NSMutableArray *arr = [NSMutableArray arrayWithCapacity:(NSUInteger)MAX(n, 0)];
    double viewH = self.bounds.size.height;
    for (int32_t i = 0; i < n; i++) {
        NSString *role = getS(r), *label = getS(r), *value = getS(r);
        double x = getF(r), y = getF(r), w = getF(r), h = getF(r);
        int32_t f = getI(r), kind = getI(r), a = getI(r), b = getI(r);
        ScAccess *e = [[ScAccess alloc] init];
        e.index = i;
        BOOL isSwitch = [role isEqualToString:@"AXSwitch"], isSecure = [role isEqualToString:@"AXSecureTextField"];
        e.accessibilityRole = kind == 2 ? NSAccessibilityTextAreaRole : isSwitch ? NSAccessibilityCheckBoxRole
                            : isSecure ? NSAccessibilityTextFieldRole : role;
        if (isSwitch) e.accessibilitySubrole = NSAccessibilitySwitchSubrole;
        if (isSecure) e.accessibilitySubrole = NSAccessibilitySecureTextFieldSubrole;
        if (label.length) e.accessibilityLabel = label;
        if (f & 4) e.accessibilityValue = @((f & 8) ? 1 : 0);
        else if (value.length) e.accessibilityValue = value;
        e.accessibilityFocused = (f & 1) != 0;
        e.accessibilityEnabled = (f & 2) == 0;
        e.accessibilityParent = self;
        e.accessibilityFrameInParentSpace = NSMakeRect(x, viewH - y - h, w, h);
        if (kind) { e.selLoc = MIN(a, b); e.selLen = ABS(b - a); }
        [arr addObject:e];
    }
    access = arr;
    NSAccessibilityPostNotification(self, NSAccessibilityLayoutChangedNotification);
    int32_t posts = getI(r);
    for (int32_t k = 0; k < posts; k++) {
        int32_t i = getI(r), kind = getI(r);
        if (i >= 0 && i < n)
            NSAccessibilityPostNotification(arr[(NSUInteger)i], kind == 0 ? NSAccessibilityValueChangedNotification : NSAccessibilitySelectedTextChangedNotification);
    }
    // SCALAUI_HELPER_SELFTEST: press the first element, and select the first two characters of the first text field, once
    static BOOL accessTested;
    if (getenv("SCALAUI_HELPER_SELFTEST") && !accessTested && n > 0) {
        accessTested = YES;
        [arr[0] accessibilityPerformPress];
        for (ScAccess *e in arr)
            if ([e.accessibilityRole isEqualToString:NSAccessibilityTextFieldRole]) { [e setAccessibilitySelectedTextRange:NSMakeRange(0, 2)]; break; }
    }
}
@end

// ---- menus ----
// entries: count, then per entry a kind: 0 separator; 1 item: title, id, key equivalent, modifier mask (NSEvent flags),
// enabled, checked; 2 submenu: title, then its entries
static NSMenu *readMenu(Rd *r, NSString *title) {
    NSMenu *m = [[NSMenu alloc] initWithTitle:title];
    m.autoenablesItems = NO;
    int32_t n = getI(r);
    for (int32_t i = 0; i < n && r->p < r->end; i++) {
        int32_t kind = getI(r);
        if (kind == 0) [m addItem:NSMenuItem.separatorItem];
        else if (kind == 1) {
            NSString *t = getS(r); int32_t tag = getI(r); NSString *key = getS(r); int32_t mask = getI(r), enabled = getI(r), checked = getI(r);
            NSMenuItem *it = [[NSMenuItem alloc] initWithTitle:t action:@selector(menuAction:) keyEquivalent:key];
            it.tag = tag; it.target = view;
            it.keyEquivalentModifierMask = (NSEventModifierFlags)(uint32_t)mask;
            it.enabled = enabled != 0; it.state = checked ? NSControlStateValueOn : NSControlStateValueOff;
            [m addItem:it];
        } else {
            NSString *t = getS(r);
            NSMenuItem *it = [[NSMenuItem alloc] initWithTitle:t action:nil keyEquivalent:@""];
            it.submenu = readMenu(r, t);
            [m addItem:it];
        }
    }
    return m;
}

// the application menu: About, Hide, Hide Others, Show All, Quit (asking the app to close)
static void addAppMenu(NSMenu *bar) {
    NSString *name = NSProcessInfo.processInfo.processName;
    NSMenuItem *appItem = [[NSMenuItem alloc] init];
    [bar addItem:appItem];
    NSMenu *m = [[NSMenu alloc] initWithTitle:name];
    [m addItemWithTitle:[@"About " stringByAppendingString:name] action:@selector(orderFrontStandardAboutPanel:) keyEquivalent:@""];
    [m addItem:NSMenuItem.separatorItem];
    [m addItemWithTitle:[@"Hide " stringByAppendingString:name] action:@selector(hide:) keyEquivalent:@"h"];
    NSMenuItem *others = [m addItemWithTitle:@"Hide Others" action:@selector(hideOtherApplications:) keyEquivalent:@"h"];
    others.keyEquivalentModifierMask = NSEventModifierFlagOption | NSEventModifierFlagCommand;
    [m addItemWithTitle:@"Show All" action:@selector(unhideAllApplications:) keyEquivalent:@""];
    [m addItem:NSMenuItem.separatorItem];
    NSMenuItem *quit = [m addItemWithTitle:[@"Quit " stringByAppendingString:name] action:@selector(quit:) keyEquivalent:@"q"];
    quit.target = view;
    appItem.submenu = m;
}

static NSStatusItem *tray;

static NSImage *imageOf(int pw, int ph, NSData *px, NSSize size) {
    if (pw <= 0 || ph <= 0 || px.length < (NSUInteger)pw * ph * 4) return nil;
    CGDataProviderRef provider = CGDataProviderCreateWithCFData((__bridge CFDataRef)px);
    CGColorSpaceRef cs = CGColorSpaceCreateDeviceRGB();
    CGImageRef img = CGImageCreate(pw, ph, 8, 32, (size_t)pw * 4, cs, (CGBitmapInfo)kCGImageAlphaPremultipliedLast, provider, NULL, false, kCGRenderingIntentDefault);
    NSImage *ns = [[NSImage alloc] initWithCGImage:img size:size];
    CGImageRelease(img); CGColorSpaceRelease(cs); CGDataProviderRelease(provider);
    return ns;
}

// ---- commands ----
static NSString *pasteboardType(NSString *mime) {
    if ([mime isEqualToString:@"text/plain"]) return NSPasteboardTypeString;
    if ([mime isEqualToString:@"image/png"]) return NSPasteboardTypePNG;
    return mime;
}

static void reply(int32_t id, NSData *data) {
    NSMutableData *d = msg(E_REPLY); putI(d, id); putI(d, data != nil); putB(d, data.bytes, (uint32_t)data.length); emit(d);
}
static void replyString(int32_t id, NSString *s) { reply(id, s ? [s dataUsingEncoding:NSUTF8StringEncoding] : nil); }

static void createWindow(NSString *title, double w, double h) {
    window = [[NSWindow alloc] initWithContentRect:NSMakeRect(0, 0, w, h)
        styleMask:NSWindowStyleMaskTitled | NSWindowStyleMaskClosable | NSWindowStyleMaskMiniaturizable | NSWindowStyleMaskResizable
        backing:NSBackingStoreBuffered defer:NO];
    window.releasedWhenClosed = NO;
    window.title = title;
    view = [[ScView alloc] initWithFrame:NSMakeRect(0, 0, w, h)];
    view.wantsLayer = YES;
    view.layer.contentsGravity = kCAGravityTopLeft; // until the app redraws at a new size, keep the old frame unscaled
    view.layer.backgroundColor = NSColor.windowBackgroundColor.CGColor;
    [view registerForDraggedTypes:@[NSPasteboardTypeFileURL]];
    window.contentView = view;
    window.delegate = view;
    [window center];
    NSMenu *bar = [[NSMenu alloc] init]; // the application menu until the app sets a menu bar
    addAppMenu(bar);
    NSApp.mainMenu = bar;
    [window makeKeyAndOrderFront:nil];
    [window makeFirstResponder:view];
    [NSApp activateIgnoringOtherApps:YES];
    [[NSDistributedNotificationCenter defaultCenter] addObserver:view selector:@selector(themeChanged:)
        name:@"AppleInterfaceThemeChangedNotification" object:nil];
    NSMutableData *d = msg(E_READY); putF(d, view.bounds.size.width); putF(d, view.bounds.size.height);
    putF(d, window.backingScaleFactor); putI(d, isDark()); emit(d);
    [view sendFrame];
    // testing aid: SCALAUI_HELPER_SELFTEST=1 feeds this window (only it: no system-wide events) a click, a key press, typed
    // text and an input-method composition, which the app should receive as the matching scalaui events
    if (getenv("SCALAUI_HELPER_SELFTEST")) dispatch_after(dispatch_time(DISPATCH_TIME_NOW, 500 * NSEC_PER_MSEC), dispatch_get_main_queue(), ^{
        NSPoint p = [view convertPoint:NSMakePoint(12, 34) toView:nil];
        NSEventType types[] = { NSEventTypeLeftMouseDown, NSEventTypeLeftMouseUp };
        for (int i = 0; i < 2; i++)
            [window sendEvent:[NSEvent mouseEventWithType:types[i] location:p modifierFlags:NSEventModifierFlagShift timestamp:0
                windowNumber:window.windowNumber context:nil eventNumber:0 clickCount:1 pressure:1]];
        [window sendEvent:[NSEvent keyEventWithType:NSEventTypeKeyDown location:NSZeroPoint modifierFlags:NSEventModifierFlagCommand
            timestamp:0 windowNumber:window.windowNumber context:nil characters:@"a" charactersIgnoringModifiers:@"a" isARepeat:NO keyCode:0]];
        [view setMarkedText:@"にほ" selectedRange:NSMakeRange(1, 0) replacementRange:NSMakeRange(NSNotFound, 0)];
        [view insertText:@"héllo 😀" replacementRange:NSMakeRange(NSNotFound, 0)];
    });
}

// Ends the modal loop of dialog `id` with `code`, checking again until it has been answered: a panel can take a while
// to show (seconds on a busy machine), and stopping before its modal loop runs does nothing. A run-loop timer, not
// dispatch: commands are handled in main-queue blocks, and while one waits in a modal loop no other block runs.
static void selftestAnswer(int32_t id, int32_t *answered, NSModalResponse code) {
    NSTimer *t = [NSTimer timerWithTimeInterval:0.5 repeats:YES block:^(NSTimer *timer) {
        if (*answered == id) { [timer invalidate]; return; }
        if (getenv("SCALAUI_DEBUG")) fprintf(stderr, "mac helper: self-test, dialog %d: modal window %s\n", id, NSApp.modalWindow.description.UTF8String ?: "none");
        if (NSApp.modalWindow) [NSApp stopModalWithCode:code];
    }];
    [NSRunLoop.mainRunLoop addTimer:t forMode:NSRunLoopCommonModes];
}

static void handle(NSData *frame) {
    Rd r = { frame.bytes, (const uint8_t *)frame.bytes + frame.length };
    if (r.p >= r.end) return;
    uint8_t type = *r.p++;
    switch (type) {
        case C_CREATE: { NSString *t = getS(&r); double w = getF(&r), h = getF(&r); createWindow(t, w, h); break; }
        case C_PRESENT: {
            int pw = getI(&r), ph = getI(&r), x = getI(&r), y = getI(&r), w = getI(&r), h = getI(&r);
            if ((size_t)(r.end - r.p) >= (size_t)w * h * 4) [view presentW:pw h:ph x:x y:y w:w h:h rows:r.p];
            break;
        }
        case C_SHM: {
            int32_t id = getI(&r); NSString *path = getS(&r); int pw = getI(&r), ph = getI(&r);
            replyString(id, [view shareFile:path w:pw h:ph] ? @"1" : nil);
            break;
        }
        case C_PRESENT_SHM: {
            int pw = getI(&r), ph = getI(&r), x = getI(&r), y = getI(&r), w = getI(&r), h = getI(&r);
            [view presentW:pw h:ph x:x y:y w:w h:h rows:NULL];
            emit(msg(E_PRESENTED)); // the app may write the next frame
            break;
        }
        case C_TITLE: window.title = getS(&r); break;
        case C_CURSOR: [view setCursorIcon:getI(&r)]; break;
        case C_IME: { double x = getF(&r), y = getF(&r), w = getF(&r), h = getF(&r); [view setImeRect:NSMakeRect(x, y, w, h)]; break; }
        case C_MINSIZE: { double w = getF(&r), h = getF(&r); window.contentMinSize = NSMakeSize(w, h); break; }
        case C_RESIZABLE:
            if (getI(&r)) window.styleMask |= NSWindowStyleMaskResizable; else window.styleMask &= ~NSWindowStyleMaskResizable;
            break;
        case C_FULLSCREEN: { BOOL on = getI(&r) != 0; if (on != ((window.styleMask & NSWindowStyleMaskFullScreen) != 0)) [window toggleFullScreen:nil]; break; }
        case C_MINIMIZED: if (getI(&r)) [window miniaturize:nil]; else [window deminiaturize:nil]; break;
        case C_ONTOP: window.level = getI(&r) ? NSFloatingWindowLevel : NSNormalWindowLevel; break;
        case C_VISIBLE: if (getI(&r)) [window orderFront:nil]; else [window orderOut:nil]; break;
        case C_FOCUS: [NSApp activateIgnoringOtherApps:YES]; [window makeKeyAndOrderFront:nil]; break;
        case C_ATTENTION: [NSApp requestUserAttention:NSInformationalRequest]; break;
        case C_POSITION: {
            double x = getF(&r), y = getF(&r);
            NSRect screen = (window.screen ?: NSScreen.mainScreen).frame;
            [window setFrameTopLeftPoint:NSMakePoint(x, NSMaxY(screen) - y)];
            break;
        }
        case C_ICON: {
            int pw = getI(&r), ph = getI(&r); NSData *px = getB(&r);
            NSImage *img = imageOf(pw, ph, px, NSMakeSize(pw, ph));
            if (img) NSApp.applicationIconImage = img;
            break;
        }
        case C_MENUBAR: {
            NSMenu *bar = [[NSMenu alloc] init];
            addAppMenu(bar);
            int32_t n = getI(&r);
            for (int32_t i = 0; i < n && r.p < r.end; i++) {
                NSString *t = getS(&r);
                NSMenuItem *top = [[NSMenuItem alloc] initWithTitle:t action:nil keyEquivalent:@""];
                top.submenu = readMenu(&r, t);
                [bar addItem:top];
            }
            NSApp.mainMenu = bar;
            // SCALAUI_HELPER_SELFTEST: choose the first item of the app's first menu, once
            static BOOL menuTested;
            if (getenv("SCALAUI_HELPER_SELFTEST") && !menuTested && bar.numberOfItems > 1) {
                menuTested = YES;
                for (NSMenuItem *it in [bar itemAtIndex:1].submenu.itemArray)
                    if (it.action == @selector(menuAction:)) { [NSApp sendAction:it.action to:it.target from:it]; break; }
            }
            break;
        }
        case C_TRAY: {
            int pw = getI(&r), ph = getI(&r); NSData *px = getB(&r); NSString *tip = getS(&r);
            if (tray) [NSStatusBar.systemStatusBar removeStatusItem:tray];
            tray = [NSStatusBar.systemStatusBar statusItemWithLength:NSVariableStatusItemLength];
            double h = 18; // menu-bar icons are about 18 points tall
            tray.button.image = imageOf(pw, ph, px, NSMakeSize(ph > 0 ? h * pw / ph : h, h));
            tray.button.toolTip = tip;
            tray.menu = readMenu(&r, @"");
            break;
        }
        case C_TRAY_REMOVE: if (tray) { [NSStatusBar.systemStatusBar removeStatusItem:tray]; tray = nil; } break;
        case C_ACCESS: [view setAccess:&r]; break;
        case C_CLIP_GET: { int32_t id = getI(&r); reply(id, [NSPasteboard.generalPasteboard dataForType:pasteboardType(getS(&r))]); break; }
        case C_CLIP_SET: {
            int32_t n = getI(&r);
            NSPasteboard *pb = NSPasteboard.generalPasteboard;
            [pb clearContents];
            for (int32_t i = 0; i < n; i++) { NSString *mime = getS(&r); NSData *data = getB(&r); [pb setData:data forType:pasteboardType(mime)]; }
            break;
        }
        case C_DIALOG: {
            int32_t id = getI(&r), kind = getI(&r); NSString *title = getS(&r), *arg = getS(&r);
            // SCALAUI_HELPER_SELFTEST: answer the dialog once it shows (open/save panels: cancel; alerts: the first
            // button), so the whole request/reply path runs without anyone clicking
            static int32_t answered = -1;
            if (getenv("SCALAUI_HELPER_SELFTEST")) selftestAnswer(id, &answered, kind <= 3 ? NSModalResponseCancel : NSAlertFirstButtonReturn);
            if (getenv("SCALAUI_DEBUG")) fprintf(stderr, "mac helper: dialog %d (kind %d) opening\n", id, kind);
            if (kind <= 3) {
                NSSavePanel *p = kind == 3 ? [NSSavePanel savePanel] : [NSOpenPanel openPanel];
                p.message = title;
                if (kind == 3) { if (arg.length) p.nameFieldStringValue = arg; }
                else {
                    NSOpenPanel *o = (NSOpenPanel *)p;
                    o.canChooseFiles = kind == 1; o.canChooseDirectories = kind == 2;
                    if (kind == 1 && arg.length) o.allowedFileTypes = [arg componentsSeparatedByString:@"\n"];
                }
                replyString(id, [p runModal] == NSModalResponseOK ? p.URL.path : nil);
            } else {
                NSAlert *a = [[NSAlert alloc] init];
                a.messageText = title; a.informativeText = arg;
                if (kind == 5) { [a addButtonWithTitle:@"Yes"]; [a addButtonWithTitle:@"No"]; } else [a addButtonWithTitle:@"OK"];
                replyString(id, [a runModal] == NSAlertFirstButtonReturn ? @"1" : @"0");
            }
            answered = id;
            if (getenv("SCALAUI_DEBUG")) fprintf(stderr, "mac helper: dialog %d answered\n", id);
            break;
        }
        case C_CLOSE: exit(0);
    }
}

// Reads frames on a thread of its own, so a large frame never waits for the main thread (which may be blocked writing
// events to the app), and hands them to the main thread in order.
static void *reader(void *arg) {
    (void)arg;
    for (;;) {
        uint32_t n;
        uint8_t *p = (uint8_t *)&n; size_t got = 0;
        while (got < 4) { ssize_t k = read(0, p + got, 4 - got); if (k <= 0) exit(0); got += (size_t)k; }
        NSMutableData *frame = [NSMutableData dataWithLength:n];
        p = frame.mutableBytes; got = 0;
        while (got < n) { ssize_t k = read(0, p + got, n - got); if (k <= 0) exit(0); got += (size_t)k; }
        dispatch_async(dispatch_get_main_queue(), ^{ @autoreleasepool { handle(frame); } });
    }
    return NULL;
}

int main(int argc, char **argv) {
    @autoreleasepool {
        signal(SIGPIPE, SIG_IGN);
        [NSApplication sharedApplication];
        NSApp.activationPolicy = NSApplicationActivationPolicyRegular;
        pthread_t t;
        pthread_create(&t, NULL, reader, NULL);
        [NSApp finishLaunching];
        [NSApp run];
    }
    return 0;
}
