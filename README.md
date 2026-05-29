# groovy5-builder-simplestrategy-runtime-bug

Standalone reproducer for the runtime-visibility half of
[apache/grails-core PR #15557](https://github.com/apache/grails-core/pull/15557)
row 4 (the Grails 8 / Groovy 5 / Spring Boot 4 migration PR).

## Status: root cause confirmed and fixed upstream

[Paul King confirmed this diagnosis](https://github.com/jamesfredley/groovy5-builder-simplestrategy-runtime-bug/commit/1b8feaffc)
and filed + fixed it as
[GROOVY-12040](https://issues.apache.org/jira/browse/GROOVY-12040) ("restore
@Builder retention to RUNTIME in 5.0.x"). `@Builder` had been flipped from
`@Retention(RUNTIME)` to `@Retention(SOURCE)` in Groovy 5.0.0 (GROOVY-10855
scope-creep). The fix is **merged on `master`, fix-version 5.0.7 + 6.0.0-alpha-2**.

Verified locally:

| Groovy | `Builder` retention | `getAnnotation(Builder)` |
|---|---|---|
| 4.0.31 | RUNTIME | non-null (works) |
| 5.0.6 (released) | SOURCE | **null** (the bug) |
| 5.0.7-SNAPSHOT (off `GROOVY_5_0_X`) | SOURCE | **null** - not yet backported |

So the Grails `ConfigurationBuilder` workaround must **stay until GROOVY-12040
is backported to `GROOVY_5_0_X`** and a fixed `5.0.7-SNAPSHOT` is published; the
snapshot consumed by the PR does not yet contain it.

## TL;DR

`@groovy.transform.builder.Builder` is annotated `@Retention(SOURCE)` upstream
in Apache Groovy, so the annotation is dropped by `javac` and is invisible
to `Class.getAnnotation(Builder.class)` at runtime, **on every Groovy
version**. Anything that wants to detect "this class uses
`@Builder(builderStrategy = SimpleStrategy)`" by reflecting on the class
needs a structural fallback - the annotation itself is not available.

Grails' `ConfigurationBuilder.buildRecurse()` reflected on this annotation
to decide whether to recurse-and-populate nested config objects. The
codepath worked under Groovy 4 + Spring 6 by accident (Spring's converter
chain still wrangled the `Map` into the target type). Under Groovy 5 +
Spring 7 the same null-annotation path now surfaces as a
`ConverterNotFoundException`.

| | Result |
|---|---|
| `Builder.class.getAnnotation(Retention.class).value()` | `SOURCE` |
| `MySettings.class.getAnnotation(Builder.class)` | `null` |
| `new MySettings().setHost('x').setPort(123)` | works (the bytecode setters exist) |

## Why this matters

The Grails datastore config types declare:

```groovy
@Builder(builderStrategy = SimpleStrategy, prefix = '')
@AutoClone
class ConnectionSourceSettings { ... }

@Builder(builderStrategy = SimpleStrategy, prefix = '')
@AutoClone
class MultiTenancySettings { ... }
```

`ConfigurationBuilder` previously read:

```groovy
Builder builderAnnotation = argType.getAnnotation(Builder)
if (builderAnnotation != null && builderAnnotation.builderStrategy() == SimpleStrategy) {
    // recurse into the nested type via generated setters
}
```

Because `getAnnotation(Builder)` is always null at runtime, the recursion
never happened. Under Groovy 4 + Spring 6 the downstream Spring converter
chain still managed to bind a `LinkedHashMap` into `ConnectionSourceSettings`
some other way and tests stayed green. Under Spring 7 the binding fails with:

```
org.springframework.core.convert.ConverterNotFoundException:
  No converter found capable of converting from type [java.util.LinkedHashMap]
  to type [ConnectionSourceSettings]
```

## Grails workaround (PR #15557)

Two parts in
[`ConfigurationBuilder.groovy`](https://github.com/apache/grails-core/blob/grails8-groovy5-sb4/grails-datastore-core/src/main/groovy/org/grails/datastore/mapping/config/ConfigurationBuilder.groovy):

1. **Structural fallback.** If `getAnnotation(Builder)` returns `null`,
   check for a public no-arg constructor on a Grails-package class with
   no obvious primitive/collection shape:
   ```groovy
   if (builderAnnotation != null && builderAnnotation.builderStrategy() == SimpleStrategy ||
           isLikelyBuilderType(argType)) { ... }
   ```
2. **Spring 7 exception catch.** Catch `ConverterNotFoundException` and
   re-fetch the raw value as `Object.class`, then populate the target
   manually via Groovy property access.

## Why this is really an upstream Groovy issue

The cleanest fix is to bump `@Builder`'s `@Retention` from `SOURCE` to
`RUNTIME` (or at least `CLASS`) so reflection-based detection works
correctly without a per-callsite heuristic. The Grails workaround is a
workaround, not the proper fix.

## Moving parts

```
src/main/groovy/
├── MySettings.groovy   # tiny class annotated @Builder(SimpleStrategy)
│                       # mirrors ConnectionSourceSettings shape
└── Main.groovy         # reflects on MySettings, prints:
                        #   - Builder annotation retention policy
                        #   - getAnnotation(Builder) result (always null)
                        #   - SimpleStrategy setters work (they do)
```

## Run

```bash
./gradlew run
./gradlew run -PgroovyVersion=5.0.6-SNAPSHOT   # same result
./gradlew run -PgroovyVersion=4.0.31           # same result
```

Use `--rerun-tasks` to force re-execution after switching versions.

## Expected output (identical on every Groovy version - this is the point)

```
Groovy 5.0.6-SNAPSHOT on Java 21

[case] Class.getAnnotation(Builder.class) on a @Builder(SimpleStrategy) class
  Builder.class declared retention : SOURCE
  MySettings.getAnnotation(Builder): null
  -> NOT visible at runtime (this is the latent issue)
[case] SimpleStrategy generated setters return `this` for fluent chaining
  host=remotehost port=5433

==== summary ====
  @Builder annotation visible at runtime via getAnnotation(Builder) : NO
  SimpleStrategy generated setters work                              : YES

  ConfigurationBuilder.argType.getAnnotation(Builder) returns null - the Grails workaround is required.
```

## Scope of this reproducer

This is the **diagnostic** reproducer, not the full Spring binding stack.
The full failure mode requires Spring Boot 4 + Spring 7 +
`org.springframework.core.env.PropertyResolver.getProperty(prefix, MySettings)`
on a property tree that supplies a `Map<String,Object>` to be coerced into
`MySettings`. That would pull in spring-boot, jackson, micrometer and the
full Spring autoconfig graph - far more than needed to file an upstream
Apache Groovy ticket requesting `@Builder` retention promotion.

The interesting upstream question this repro answers in one command:
**why does `getAnnotation(Builder)` return null even though I just
annotated the class with it?** Answer: the annotation's own
`@Retention(SOURCE)`. This is the part that needs fixing upstream.

## Versions tracked from the Grails PR

| Component | Version |
|---|---|
| Java | 21 |
| Gradle | 9.4.1 |
| Groovy | 5.0.6-SNAPSHOT (default), override with `-PgroovyVersion=...` |

## License

Apache License 2.0.
