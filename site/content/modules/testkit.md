---
title: testkit
section: Modules
order: 21
description: LoggedSuite, the shared munit base class for Scala Native tests.
---
# testkit

`scalaui.testkit` contains one class, `LoggedSuite`, the munit base class of scalaui's own test suites. Every module depends on it in test scope (`dependsOn(testkit % Test)`). It is not published, so it is only available inside the scalaui build.

```scala
abstract class LoggedSuite extends munit.FunSuite
```

It adds a munit test transform that appends the name, exception and cause of every failing test to `target/test-failures.log`, because sbt shows no per-test output for Scala Native test processes. See the [Testing guide](../testing.md) for the headless and snapshot harnesses.

```scala
import scalaui.testkit.LoggedSuite

class MySuite extends LoggedSuite:
  test("addition") { assertEquals(1 + 1, 2) }
```
