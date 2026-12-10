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
#include <pthread.h>
#include <unistd.h>

enum { C_CREATE = 1, C_PRESENT, C_TITLE, C_CURSOR, C_IME, C_MINSIZE, C_RESIZABLE, C_FULLSCREEN, C_MINIMIZED, C_ONTOP,
       C_VISIBLE, C_FOCUS, C_ATTENTION, C_POSITION, C_ICON, C_CLIP_GET, C_CLIP_SET, C_DIALOG, C_CLOSE };
enum { E_READY = 1, E_MOUSE, E_SCROLL, E_KEYDOWN, E_KEYUP, E_TEXT, E_COMPOSE, E_RESIZE, E_FOCUS, E_THEME, E_CLOSE,
       E_DROP, E_MOVED, E_REPLY };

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

static NSWindow *window;
static ScView *view;

@implementation ScView {
    uint8_t *fb; int fbW, fbH;
    NSString *marked;
    NSRect imeRect;
    NSCursor *cursor; BOOL hidden;
    NSTrackingArea *tracking;
    int32_t lastTheme;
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
- (void)presentW:(int)pw h:(int)ph x:(int)x y:(int)y w:(int)w h:(int)h rows:(const uint8_t *)src {
    if (pw <= 0 || ph <= 0) return;
    if (pw != fbW || ph != fbH) { free(fb); fb = calloc((size_t)pw * ph, 4); fbW = pw; fbH = ph; }
    if (x < 0 || y < 0 || w < 0 || h < 0 || x + w > pw || y + h > ph) return;
    for (int r = 0; r < h; r++) memcpy(fb + ((size_t)(y + r) * pw + x) * 4, src + (size_t)r * w * 4, (size_t)w * 4);
    // Core Animation may read an image's memory until the next commit: each frame gets its own copy
    CFDataRef data = CFDataCreate(NULL, fb, (CFIndex)pw * ph * 4);
    CGDataProviderRef provider = CGDataProviderCreateWithCFData(data);
    CGColorSpaceRef cs = CGColorSpaceCreateDeviceRGB();
    CGImageRef img = CGImageCreate(pw, ph, 8, 32, (size_t)pw * 4, cs, (CGBitmapInfo)kCGImageAlphaPremultipliedLast, provider, NULL, false, kCGRenderingIntentDefault);
    [CATransaction begin];
    [CATransaction setDisableActions:YES];
    self.layer.contentsScale = window.backingScaleFactor;
    self.layer.contents = (__bridge id)img;
    [CATransaction commit];
    // debugging aid: SCALAUI_HELPER_DUMP=<file.png> writes every frame the app presents
    const char *dump = getenv("SCALAUI_HELPER_DUMP");
    if (dump) {
        NSBitmapImageRep *rep = [[NSBitmapImageRep alloc] initWithCGImage:img];
        [[rep representationUsingType:NSBitmapImageFileTypePNG properties:@{}] writeToFile:@(dump) atomically:YES];
    }
    CGImageRelease(img); CGColorSpaceRelease(cs); CGDataProviderRelease(provider); CFRelease(data);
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
@end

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
            if (pw <= 0 || ph <= 0 || px.length < (NSUInteger)pw * ph * 4) break;
            CGDataProviderRef provider = CGDataProviderCreateWithCFData((__bridge CFDataRef)px);
            CGColorSpaceRef cs = CGColorSpaceCreateDeviceRGB();
            CGImageRef img = CGImageCreate(pw, ph, 8, 32, (size_t)pw * 4, cs, (CGBitmapInfo)kCGImageAlphaPremultipliedLast, provider, NULL, false, kCGRenderingIntentDefault);
            NSApp.applicationIconImage = [[NSImage alloc] initWithCGImage:img size:NSMakeSize(pw, ph)];
            CGImageRelease(img); CGColorSpaceRelease(cs); CGDataProviderRelease(provider);
            break;
        }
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
        // the application menu, with Quit (Cmd+Q) asking the app to close
        NSMenu *bar = [[NSMenu alloc] init];
        NSMenuItem *appItem = [[NSMenuItem alloc] init];
        [bar addItem:appItem];
        NSMenu *appMenu = [[NSMenu alloc] init];
        NSString *name = NSProcessInfo.processInfo.processName;
        NSMenuItem *quit = [[NSMenuItem alloc] initWithTitle:[@"Quit " stringByAppendingString:name] action:@selector(quit:) keyEquivalent:@"q"];
        [appMenu addItem:quit];
        appItem.submenu = appMenu;
        NSApp.mainMenu = bar;
        pthread_t t;
        pthread_create(&t, NULL, reader, NULL);
        [NSApp finishLaunching];
        [NSApp run];
    }
    return 0;
}
