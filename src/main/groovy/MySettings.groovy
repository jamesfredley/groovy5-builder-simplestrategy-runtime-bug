import groovy.transform.builder.Builder
import groovy.transform.builder.SimpleStrategy

/**
 * Mirrors the relevant slice of the Grails datastore config classes
 * (`ConnectionSourceSettings`, `MultiTenancySettings`) that drive the
 * `apache/grails-core` PR #15557 row 4 workaround.
 *
 * `@Builder(builderStrategy = SimpleStrategy)` generates `setHost`/`setPort`
 * setters that return `this` for fluent chaining, BUT the annotation itself
 * is `@Retention(SOURCE)` upstream in Apache Groovy, so it is invisible to
 * `Class.getAnnotation(Builder)` at runtime regardless of Groovy version.
 */
@Builder(builderStrategy = SimpleStrategy, prefix = '')
class MySettings {
    String host = 'localhost'
    int port = 5432
}
