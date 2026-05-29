import groovy.transform.builder.Builder
import groovy.transform.builder.SimpleStrategy

import java.lang.annotation.Annotation

/**
 * Reproducer for the runtime-visibility half of the
 * `apache/grails-core` PR #15557 row 4 workaround.
 *
 * Grails `ConfigurationBuilder.buildRecurse()` reads
 * `argType.getAnnotation(Builder)` to detect whether a nested config object
 * uses `@Builder(builderStrategy = SimpleStrategy)` (in which case it
 * recurses and populates the object via the generated setters). On every
 * supported Groovy version that lookup returns `null` because the upstream
 * `@groovy.transform.builder.Builder` annotation carries `@Retention(SOURCE)`
 * - the annotation is dropped by `javac` and never reaches the class file.
 *
 * Under Groovy 4 + Spring 6 this returned-null code path happened to work
 * because Spring's converter chain still successfully bound a `Map` into
 * the nested type. Under Groovy 5 + Spring 7 the same null causes
 * `ConfigurationBuilder` to skip the recursion AND Spring 7's resolver
 * throws `ConverterNotFoundException` instead of the previous
 * `ConversionFailedException`, surfacing the latent retention bug.
 *
 * The PR workaround in `ConfigurationBuilder.groovy` adds an
 * `isLikelyBuilderType()` structural heuristic and a
 * `ConverterNotFoundException` catch so the recursion still happens even
 * without a runtime-visible `@Builder` annotation.
 *
 * This reproducer demonstrates the underlying retention behaviour. It does
 * NOT exercise the full Spring binding path - that would require pulling in
 * spring-boot, spring-context and a `PropertyResolver` setup. The thing
 * Grails actually needs upstream is for `@Builder` to be promoted to
 * `@Retention(RUNTIME)` (or at minimum `CLASS`) so reflection-based
 * detection works without a side-channel heuristic.
 */
class Main {

    static void main(String[] args) {
        println "Groovy ${GroovySystem.version} on Java ${System.getProperty('java.version')}"
        println()

        boolean retentionVisibleAtRuntime = checkBuilderAnnotationRetention()
        boolean settersWorkAsExpected = checkSettersChainAsExpected()

        println()
        println '==== summary ===='
        println "  @Builder annotation visible at runtime via getAnnotation(Builder) : ${retentionVisibleAtRuntime ? 'YES' : 'NO'}"
        println "  SimpleStrategy generated setters work                              : ${settersWorkAsExpected ? 'YES' : 'NO'}"
        println()
        println(retentionVisibleAtRuntime
                ? '  ConfigurationBuilder.argType.getAnnotation(Builder) would succeed.'
                : '  ConfigurationBuilder.argType.getAnnotation(Builder) returns null - the Grails workaround is required.')

        System.exit(settersWorkAsExpected ? 0 : 1)
    }

    static boolean checkBuilderAnnotationRetention() {
        println '[case] Class.getAnnotation(Builder.class) on a @Builder(SimpleStrategy) class'
        Annotation a = MySettings.class.getAnnotation(Builder.class)
        println "  Builder.class declared retention : ${Builder.class.getAnnotation(java.lang.annotation.Retention.class)?.value()}"
        println "  MySettings.getAnnotation(Builder): ${a}"
        boolean visible = a != null
        if (visible) {
            println "  -> visible. builderStrategy = ${a.builderStrategy().simpleName}"
        } else {
            println '  -> NOT visible at runtime (this is the latent issue)'
        }
        return visible
    }

    static boolean checkSettersChainAsExpected() {
        // @Builder(builderStrategy = SimpleStrategy, prefix = '') generates
        // fluent setters named after the property (host(...) / port(...)) that
        // return `this`. (With the default prefix they would be setHost/setPort.)
        // The plain JavaBean property setters (void setHost(...)) also exist, so
        // calling setHost(...).setPort(...) would NPE on the void return - that
        // is a JavaBean/Builder naming distinction, not a Groovy-version bug.
        println '[case] SimpleStrategy generated fluent setters (prefix = \'\') return `this` for chaining'
        try {
            def s = new MySettings()
                    .host('remotehost')
                    .port(5433)
            println "  host=${s.host} port=${s.port}"
            return s.host == 'remotehost' && s.port == 5433
        } catch (Throwable t) {
            println "  threw ${t.class.simpleName}: ${t.message ?: '(null)'}"
            return false
        }
    }
}
