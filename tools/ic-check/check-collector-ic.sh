#!/bin/bash
# Run after publishing KCP to Maven Local. Exercise real Kotlin IC across two implementation edges.
set -eu
plugin=${1:?usage: $0 <plugin-version> [kotlin-version] [gradle-options...]}
kotlin=${2:-2.4.0}
shift
if [ "$#" -gt 0 ]; then shift; fi
repo=$(cd "$(dirname "$0")/../.." && pwd)
work=$(mktemp -d "${TMPDIR:-/tmp}/kcp-collector-ic.XXXXXX")
echo "Collector test project: $work"
cd "$work"
cat > settings.gradle.kts <<EOF
pluginManagement {
    plugins {
        kotlin("jvm") version "$kotlin"
        id("io.insert-koin.compiler.plugin") version "$plugin"
    }
    repositories { mavenLocal(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement { repositories { mavenLocal(); mavenCentral() } }
rootProject.name = "collector-ic"
include(":leaf", ":feature", ":app")
EOF

for project in leaf feature app; do
    mkdir -p "$project/src/main/kotlin"
    cat > "$project/build.gradle.kts" <<'EOF'
plugins {
    kotlin("jvm")
    id("io.insert-koin.compiler.plugin")
}
dependencies {
    implementation("io.insert-koin:koin-core:4.2.2")
    implementation("io.insert-koin:koin-annotations:4.2.2")
    if (project.name == "feature") implementation(project(":leaf"))
    if (project.name == "app") implementation(project(":feature"))
}
koinCompiler { flattenModules.set(providers.gradleProperty("disableIn").orNull != project.name) }
EOF
done
cat >> app/build.gradle.kts <<'EOF'
apply(plugin = "application")
extensions.configure<JavaApplication> { mainClass.set("app.MainKt") }
tasks.register<JavaExec>("probe") {
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("app.MainKt")
}
EOF

leaf() {
    cat > leaf/src/main/kotlin/Leaf.kt <<EOF
package leaf
import org.koin.core.annotation.*
class Token(val value: String)
@Module class Leaf {
    $1
    @Singleton fun token() = Token($2)
}
EOF
}
feature() {
    cat > feature/src/main/kotlin/Feature.kt <<EOF
package feature
import org.koin.core.annotation.*
class Service(val value: String)
@Module(includes = [${1:-leaf.Leaf}::class]) class Feature {
    @Singleton fun service(token: leaf.Token) = Service(token.value)
}
EOF
}
feature
cat > app/src/main/kotlin/Main.kt <<'EOF'
package app
import org.koin.core.annotation.KoinApplication
import org.koin.plugin.module.dsl.koinApplication
@KoinApplication(modules = [feature.Feature::class]) class App
fun main() {
    val app = koinApplication<App>()
    println("VALUE=" + app.koin.get<feature.Service>().value)
    app.close()
}
EOF

probe() {
    local expected=$1
    shift
    "$repo/gradlew" -p "$work" --no-build-cache :app:probe "$@" > "$expected.log" 2>&1 ||
        { tail -50 "$expected.log"; exit 1; }
    grep -Fx "VALUE=${expected%%-*}" "$expected.log"
}
collector() {
    javap -p -classpath feature/build/classes/kotlin/main feature.Feature | grep -q __koinCollectModules
}
# The runtime fallback can mask a stale call. Check the actual invoke instructions too.
callsLeafCollector() {
    javap -p -c -classpath feature/build/classes/kotlin/main feature.Feature |
        grep -q 'leaf/Leaf.__koinCollectModules:'
}
callsFeatureCollector() {
    javap -p -c -classpath app/build/classes/kotlin/main app.MainKt |
        grep -q 'feature/Feature.__koinCollectModules:'
}
leaf '' '"stateless"'
probe stateless "$@"
collector && callsLeafCollector && callsFeatureCollector || { echo "No collector in baseline"; exit 1; }
leaf 'private val value = "stateful"' value
probe stateful "$@"
javap -p -classpath leaf/build/classes/kotlin/main leaf.Leaf | grep -q __koinCollectModules ||
    { echo "No collector on stateful leaf"; exit 1; }
collector || { echo "No collector on feature with stateful leaf"; exit 1; }
leaf '' '"stateless"'
probe stateless-restored "$@"
collector || { echo "Collector not restored"; exit 1; }
probe stateless-leafOff -PdisableIn=leaf "$@"
collector || { echo "A disabled dependency removed the feature collector"; exit 1; }
if callsLeafCollector; then echo "Stale call to leaf collector"; exit 1; fi
probe stateless-featureOff -PdisableIn=feature "$@"
if callsFeatureCollector; then echo "Stale call to feature collector"; exit 1; fi
probe stateless-restoredAgain "$@"
collector && callsLeafCollector && callsFeatureCollector ||
    { echo "Collector not restored after option change"; exit 1; }

# A hidden function inherited from another library registers the base class only.
cat > leaf/src/main/kotlin/Leaf.kt <<'EOF'
package leaf
import org.koin.core.annotation.Module
@Module open class Parent
EOF
cat > feature/src/main/kotlin/Feature.kt <<'EOF'
package feature
import org.koin.core.annotation.*
class Service(val value: String)
@Module class Child : leaf.Parent() {
    @Singleton fun service() = Service("child")
}
@Module(includes = [Child::class]) class Feature
EOF
probe child "$@"
echo "Collector incremental checks passed"

# Freeze both consumers. Replace only the producer JAR, without giving Kotlin IC
# a chance to repair a stale call site in either feature or app.
feature
leaf '' '"original"'
"$repo/gradlew" -p "$work" --no-build-cache :app:installDist "$@" > dist.log 2>&1 ||
    { tail -50 dist.log; exit 1; }
dist=app/build/install/app
callsLeafCollector && callsFeatureCollector || { echo "Missing call in frozen consumers"; exit 1; }
"$dist/bin/app" | grep -Fx VALUE=original
replaceJar() {
    local expected=$1
    shift
    "$repo/gradlew" -p "$work" --no-build-cache :leaf:jar "$@" > "jar-$expected.log" 2>&1 ||
        { tail -50 "jar-$expected.log"; exit 1; }
    cp leaf/build/libs/leaf.jar "$dist/lib/leaf.jar"
    "$dist/bin/app" | grep -Fx "VALUE=$expected"
}
leaf 'private val value = "replacement"' value
replaceJar replacement "$@"
leaf '' '"disabled"'
replaceJar disabled -PdisableIn=leaf "$@"
if javap -p -classpath "$dist/lib/leaf.jar" leaf.Leaf | grep -q __koinCollectModules; then
    echo "Expected a replacement without a leaf collector"; exit 1
fi

# Also exercise a missing collector at the typed entry point.
"$repo/gradlew" -p "$work" --no-build-cache :feature:jar -PdisableIn=feature "$@" > jar-feature.log 2>&1 ||
    { tail -50 jar-feature.log; exit 1; }
cp feature/build/libs/feature.jar "$dist/lib/feature.jar"
if collector; then echo "Expected a replacement without a feature collector"; exit 1; fi
"$dist/bin/app" | grep -Fx VALUE=disabled
echo "Collector binary replacement checks passed"

# A nested module is rejected at its declaration, as it fails without collection.
cat > leaf/src/main/kotlin/Leaf.kt <<'EOF'
package leaf
import org.koin.core.annotation.*
class Token(val value: String)
class Holder {
    @Module companion object {
        @Singleton fun token() = Token("nested")
    }
}
EOF
if "$repo/gradlew" -p "$work" --no-build-cache :leaf:compileKotlin "$@" > companion.log 2>&1; then
    echo "Expected KOIN-D009 for a companion module"
    exit 1
fi
grep -q 'KOIN-D009' companion.log || { tail -50 companion.log; exit 1; }
echo "Collector companion check passed"
