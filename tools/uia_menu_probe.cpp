// What a screen reader's UI Automation sees of a scalaui window's native menu, through the native COM client
// (IUIAutomation, with UIAutomationCore's own Win32 proxies; the .NET client on CI runners shows no standard Win32
// parts). Run `<app> smoke 900` first, then this. It dumps the window's raw tree, opens File with
// WM_SYSCOMMAND(SC_KEYMENU, 'f') as Alt+F does, prints the focused element and the open popup's items, and invokes Open.
// Exit code 0 when the app's elements, the menu bar, the popup's "Open" item and focus on a menu item were all seen,
// and the window's children are not another window.
//
//   clang++ tools/uia_menu_probe.cpp -o uia_menu_probe.exe -lole32 -loleaut32 -luser32
#include <windows.h>
#include <uiautomation.h>
#include <stdio.h>
#include <string>

static IUIAutomation *uia;

static std::string narrow(BSTR b) {
    if (!b) return "";
    int n = WideCharToMultiByte(CP_UTF8, 0, b, -1, 0, 0, 0, 0);
    std::string s(n, 0);
    WideCharToMultiByte(CP_UTF8, 0, b, -1, &s[0], n, 0, 0);
    s.resize(n ? n - 1 : 0);
    return s;
}
static std::string describe(IUIAutomationElement *e) {
    if (!e) return "none";
    BSTR name = NULL, cls = NULL; CONTROLTYPEID type = 0;
    e->get_CurrentName(&name); e->get_CurrentClassName(&cls); e->get_CurrentControlType(&type);
    char buf[512];
    snprintf(buf, sizeof buf, "type %d name '%s' class '%s'", (int)type, narrow(name).c_str(), narrow(cls).c_str());
    SysFreeString(name); SysFreeString(cls);
    return buf;
}
static bool nameStarts(IUIAutomationElement *e, const char *prefix) {
    BSTR name = NULL; e->get_CurrentName(&name);
    bool r = narrow(name).rfind(prefix, 0) == 0;
    SysFreeString(name);
    return r;
}
// prints the raw tree under `e` to `depth`; returns whether an element of `type` was seen
static bool dump(IUIAutomationTreeWalker *walker, IUIAutomationElement *e, int depth, int maxDepth, CONTROLTYPEID type) {
    bool seen = false;
    IUIAutomationElement *c = NULL;
    walker->GetFirstChildElement(e, &c);
    while (c) {
        printf("probe: %*s%s\n", depth * 2, "", describe(c).c_str());
        CONTROLTYPEID t = 0; c->get_CurrentControlType(&t);
        if (t == type) seen = true;
        if (depth < maxDepth && dump(walker, c, depth + 1, maxDepth, type)) seen = true;
        IUIAutomationElement *next = NULL;
        walker->GetNextSiblingElement(c, &next);
        c->Release();
        c = next;
    }
    return seen;
}

int main() {
    CoInitializeEx(NULL, COINIT_MULTITHREADED);
    if (FAILED(CoCreateInstance(__uuidof(CUIAutomation), NULL, CLSCTX_INPROC_SERVER, __uuidof(IUIAutomation), (void **)&uia))) {
        printf("probe: no IUIAutomation\n");
        return 2;
    }
    HWND hwnd = NULL;
    for (int i = 0; i < 100 && !hwnd; i++) { hwnd = FindWindowW(L"ScalauiWindow", NULL); if (!hwnd) Sleep(100); }
    if (!hwnd) { printf("probe: no scalaui window\n"); return 3; }
    Sleep(1000);
    IUIAutomationElement *win = NULL;
    uia->ElementFromHandle(hwnd, &win);
    IUIAutomationTreeWalker *raw = NULL;
    uia->get_RawViewWalker(&raw);
    printf("probe: window %s\n", describe(win).c_str());
    printf("probe: raw view:\n");
    bool menuBar = dump(raw, win, 1, 1, UIA_MenuBarControlTypeId);
    IUIAutomationTreeWalker *control = NULL;
    uia->get_ControlViewWalker(&control);
    printf("probe: control view:\n");
    bool menuBarControl = dump(control, win, 1, 1, UIA_MenuBarControlTypeId);
    printf("probe: menu bar in the tree: raw %s, control %s\n", menuBar ? "yes" : "no", menuBarControl ? "yes" : "no");
    // the app's own elements, the way a screen reader searches: FindAll over the descendants
    bool content = false;
    {
        IUIAutomationCondition *all = NULL;
        uia->CreateTrueCondition(&all);
        IUIAutomationElementArray *found = NULL;
        if (SUCCEEDED(win->FindAll(TreeScope_Descendants, all, &found)) && found) {
            int n = 0; found->get_Length(&n);
            for (int i = 0; i < n; i++) {
                IUIAutomationElement *e = NULL; found->GetElement(i, &e);
                printf("probe: descendant %s\n", describe(e).c_str());
                CONTROLTYPEID t = 0; e->get_CurrentControlType(&t);
                if (t == UIA_ButtonControlTypeId && nameStarts(e, "OK")) content = true;
                e->Release();
            }
        }
    }
    printf("probe: the app's elements among the descendants: %s\n", content ? "yes" : "no");

    // a process may bring another window forward right after a key event (the foreground lock lets it)
    keybd_event(VK_MENU, 0, 0, 0); keybd_event(VK_MENU, 0, KEYEVENTF_KEYUP, 0);
    SetForegroundWindow(hwnd);
    Sleep(300);
    PostMessageW(hwnd, WM_SYSCOMMAND, SC_KEYMENU, 'f');
    HWND popup = NULL;
    for (int i = 0; i < 30 && !popup; i++) { Sleep(100); popup = FindWindowW(L"#32768", NULL); }
    Sleep(300);
    IUIAutomationElement *focused = NULL;
    uia->GetFocusedElement(&focused);
    printf("probe: focused while File is open: %s\n", describe(focused).c_str());
    CONTROLTYPEID focusType = 0;
    if (focused) focused->get_CurrentControlType(&focusType);
    bool focusOnMenu = focusType == UIA_MenuItemControlTypeId; // File in the bar, or an item of the popup
    bool openSeen = false;
    if (popup) {
        IUIAutomationElement *menu = NULL;
        uia->ElementFromHandle(popup, &menu);
        printf("probe: popup %s\n", describe(menu).c_str());
        IUIAutomationCondition *all = NULL;
        uia->CreateTrueCondition(&all);
        IUIAutomationElementArray *items = NULL;
        if (menu && SUCCEEDED(menu->FindAll(TreeScope_Descendants, all, &items)) && items) {
            int n = 0; items->get_Length(&n);
            for (int i = 0; i < n; i++) {
                IUIAutomationElement *it = NULL; items->GetElement(i, &it);
                printf("probe:   %s\n", describe(it).c_str());
                if (!openSeen && nameStarts(it, "Open")) {
                    openSeen = true;
                    IUIAutomationInvokePattern *inv = NULL;
                    if (SUCCEEDED(it->GetCurrentPatternAs(UIA_InvokePatternId, __uuidof(IUIAutomationInvokePattern), (void **)&inv)) && inv) {
                        HRESULT hr = inv->Invoke();
                        printf("probe: invoked Open: hr=%08lx\n", (unsigned long)hr);
                        inv->Release();
                    }
                }
                it->Release();
            }
        }
    } else printf("probe: no popup menu window\n");
    if (!openSeen) PostMessageW(hwnd, WM_KEYDOWN, VK_ESCAPE, 0); // close the menu if it is still open
    // the app's root must merge with the window (not show up again inside it, see scalaui_uia.c)
    bool nested = false;
    {
        IUIAutomationElement *c = NULL;
        control->GetFirstChildElement(win, &c);
        while (c) {
            CONTROLTYPEID t = 0; c->get_CurrentControlType(&t);
            if (t == UIA_WindowControlTypeId) nested = true;
            IUIAutomationElement *next = NULL; control->GetNextSiblingElement(c, &next); c->Release(); c = next;
        }
    }
    printf("probe: elements %s, menu bar %s, Open in the popup %s, focus on a menu item %s, root nested in the window %s\n",
           content ? "yes" : "no", menuBar || menuBarControl ? "yes" : "no", openSeen ? "yes" : "no", focusOnMenu ? "yes" : "no",
           nested ? "yes" : "no");
    return content && (menuBar || menuBarControl) && openSeen && focusOnMenu && !nested ? 0 : 1;
}
