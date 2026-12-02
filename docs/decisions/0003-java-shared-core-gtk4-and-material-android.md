---
status: accepted
date: 2026-12-01
decision-makers: anabelle2001
---

# One Java codebase: shared core, GTK4 desktop (java-gi), Material Android

## Context and Problem Statement

We need a Linux desktop app and an Android app. Keeping one language and one
codebase makes the protocol logic easier to maintain.

## Considered Options

* Python everywhere (PyGObject GTK3 + BeeWare Toga / Kivy on Android)
* Rust core + gtk-rs (GTK3 bindings unmaintained) + Kotlin UI on Android
* Java everywhere: shared `core` library, GTK4 desktop via java-gi, Android with Material Components

## Decision Outcome

Chosen option: **Java everywhere**.

* `core/` — plain Java, no platform dependencies: Tile protocol, crypto,
  QR/provisioning format, storage model, optional API client.
* `gtk/` — desktop app, **GTK 4** through [java-gi](https://java-gi.org/).
  (GTK 3 was the original wish, but the only Java GTK 3 binding, java-gnome,
  is dead; the owner chose GTK 4.)
* `android/` — Android app using **Material Design** components.

Java language levels: `gtk/` uses Java 25 (needed by java-gi). `core/` must
also run on Android, so it targets Java 17 (raise to 21 only once CI proves
Android builds accept it).

### Consequences

* Good, because Android's Bluetooth API is native Java — no bridge layer.
* Good, because protocol code is written and tested once.
* Bad, because `core/` cannot use Java language/library features newer than Android supports.

## More Information

Decided by the project owner in the conversation that created the project
("yes, use java with gtk-4", "use material UI on the android side").
