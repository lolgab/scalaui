// What VoiceOver gets from a scalaui window on macOS, through the same Accessibility API: finds the window titled
// "scalaui smoke" among the running applications (the app itself, or the Intel Mac helper that owns the window of a
// Cosmopolitan build), prints its accessibility tree, presses the button "OK" and selects the first two characters of
// the text field "Name". `demo smoke` must be running (it prints the events these actions cause). Exit code 0 when the
// tree has the smoke test's elements and both actions were accepted; 2 when this process may not use the API.
//
//   swift tools/ax_check.swift
import AppKit
import ApplicationServices

func attr(_ e: AXUIElement, _ name: String) -> AnyObject? {
    var v: AnyObject?
    return AXUIElementCopyAttributeValue(e, name as CFString, &v) == .success ? v : nil
}
func str(_ e: AXUIElement, _ name: String) -> String { (attr(e, name) as? String) ?? "" }
func children(_ e: AXUIElement) -> [AXUIElement] { (attr(e, kAXChildrenAttribute) as? [AXUIElement]) ?? [] }

print("ax: trusted \(AXIsProcessTrusted())")
var window: AXUIElement?
var owner = ""
for _ in 0..<40 where window == nil {
    for app in NSWorkspace.shared.runningApplications {
        let a = AXUIElementCreateApplication(app.processIdentifier)
        for w in (attr(a, kAXWindowsAttribute) as? [AXUIElement]) ?? [] where str(w, kAXTitleAttribute) == "scalaui smoke" {
            window = w; owner = "\(app.localizedName ?? "?") (pid \(app.processIdentifier))"
        }
    }
    if window == nil { Thread.sleep(forTimeInterval: 0.25) }
}
guard let win = window else {
    print("ax: FAIL window 'scalaui smoke' not found\(AXIsProcessTrusted() ? "" : " (this process is not trusted for accessibility)")")
    exit(AXIsProcessTrusted() ? 1 : 2)
}
print("ax: window of \(owner)")
var all: [AXUIElement] = []
func walk(_ e: AXUIElement, _ depth: Int) {
    for c in children(e) {
        all.append(c)
        print("ax: \(String(repeating: "  ", count: depth))\(str(c, kAXRoleAttribute)) '\(str(c, kAXTitleAttribute))\(str(c, kAXDescriptionAttribute))' value '\((attr(c, kAXValueAttribute)).map { "\($0)" } ?? "")'")
        if depth < 4 { walk(c, depth + 1) }
    }
}
walk(win, 1)
func named(_ n: String) -> AXUIElement? {
    all.first { str($0, kAXTitleAttribute) == n || str($0, kAXDescriptionAttribute) == n || str($0, kAXLabelValueAttribute) == n }
}
var ok = true
if let button = named("OK") {
    let r = AXUIElementPerformAction(button, kAXPressAction as CFString)
    print("ax: press OK -> \(r.rawValue)"); if r != .success { ok = false }
} else { print("ax: FAIL no element 'OK'"); ok = false }
if let field = named("Name") {
    print("ax: Name value '\(str(field, kAXValueAttribute))' role \(str(field, kAXRoleAttribute))")
    var range = CFRange(location: 0, length: 2)
    let r = AXUIElementSetAttributeValue(field, kAXSelectedTextRangeAttribute as CFString, AXValueCreate(.cfRange, &range)!)
    print("ax: select 0..2 -> \(r.rawValue)"); if r != .success { ok = false }
} else { print("ax: FAIL no element 'Name'"); ok = false }
for n in ["Agree", "Volume"] where named(n) == nil { print("ax: FAIL no element '\(n)'"); ok = false }
print(ok ? "ax: ok" : "ax: FAIL")
exit(ok ? 0 : 1)
