#!/bin/bash
# Real dependency IR and JVM lowering are not exercised by single-compilation box tests.
set -eu
plugin=${1:?usage: $0 <plugin-version> [kotlin-version] [gradle-options...]}
kotlin=${2:-2.5.0}
shift
if [ "$#" -gt 0 ]; then shift; fi
repo=$(cd "$(dirname "$0")/../.." && pwd)
work=$(mktemp -d "${TMPDIR:-/tmp}/kcp-boundaries.XXXXXX")
echo "Collector boundary tests: $work"
cd "$work"
lib=lib/src/main/kotlin
app=app/src/main/kotlin
mkdir -p "$lib" "$app"
cat > settings.gradle.kts <<EOF
pluginManagement {
    repositories { mavenLocal(); mavenCentral(); gradlePluginPortal() }
    plugins {
        kotlin("jvm") version "$kotlin"
        id("io.insert-koin.compiler.plugin") version "$plugin"
    }
}
dependencyResolutionManagement { repositories { mavenLocal(); mavenCentral() } }
rootProject.name = "collector-boundaries"
include(":lib", ":app")
EOF
for project in lib app; do
    cat > "$project/build.gradle.kts" <<'EOF'
plugins {
    kotlin("jvm")
    id("io.insert-koin.compiler.plugin")
}
dependencies {
    if (project.name == "lib" || !providers.gradleProperty("noCore").isPresent) {
        implementation("io.insert-koin:koin-core:4.2.2")
    }
    implementation("io.insert-koin:koin-annotations:4.2.2")
}
val plain = if (project.name == "lib") "plainLib" else "plainApp"
val interfaces = providers.gradleProperty("interfaces").isPresent
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    if (interfaces) compilerOptions.freeCompilerArgs.add("-jvm-default=disable")
}
koinCompiler {
    compileSafety.set(!providers.gradleProperty("runtimeOnly").isPresent)
    flattenModules.set(!providers.gradleProperty(plain).isPresent)
}
EOF
done
cat >> app/build.gradle.kts <<'EOF'
dependencies { implementation(project(":lib")) }
tasks.register<JavaExec>("probe") {
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("app.MainKt")
}
// Runs app classes compiled earlier against the library as it is now, without recompiling the app.
tasks.register<JavaExec>("staleProbe") {
    classpath = files("stale") + configurations.runtimeClasspath.get()
    mainClass.set("app.MainKt")
}
EOF
options=("$@")
run() {
    local name=$1
    shift
    "$repo/gradlew" -p "$work" --no-build-cache ${options[@]+"${options[@]}"} clean "$@" >"$name.log" 2>&1
}
failures=0
checkCase() {
    local name=$1
    shift
    if run "$name" :app:probe "$@" && grep -Fx "OK" "$name.log" && ! grep -q 'KOIN-W008' "$name.log"; then
        echo "PASS $name"
    else
        echo "FAIL $name (see $work/$name.log)"
        failures=$((failures+1))
    fi
}

cat > "$lib/Lib.kt" <<'EOF'
package lib
import org.koin.core.annotation.*
class Token
class Config
class Network {
    @Module companion object { @Singleton fun token() = Token() }
    class Owner { @Module class Nested { @Singleton fun config() = Config() } }
}
EOF
# Even without compile safety, a library must not publish modules a Beta1 consumer loses.
if run nested-library :lib:jar -PruntimeOnly ||
    ! grep -Fq "KOIN-D009] Nested @Module 'lib.Network.Companion'" nested-library.log ||
    ! grep -Fq "KOIN-D009] Nested @Module 'lib.Network.Owner.Nested'" nested-library.log ||
    test -f lib/build/libs/lib.jar; then
    echo "FAIL nested-library"
    failures=$((failures+1))
else
    echo "PASS nested-library"
fi

# Keep all six entry points and the graph validation checks on supported public modules.
cat > "$lib/Lib.kt" <<'EOF'
package lib
import org.koin.core.annotation.*
class Token
class Config
@Module object Network { @Singleton fun token() = Token() }
@Module class Settings { @Singleton fun config() = Config() }
EOF
cat > "$app/Main.kt" <<'EOF'
package app
import lib.*
import org.koin.core.annotation.*
import org.koin.plugin.module.dsl.*
import org.koin.core.context.stopKoin
@KoinApplication(modules = [Network::class, Settings::class]) object App
fun verify(app: org.koin.core.KoinApplication) {
    check(app.koin.getOrNull<Token>() != null)
    check(app.koin.getOrNull<Config>() != null)
    app.close()
}
fun main() {
    verify(koinApplication<App>())
    try { verify(startKoin<App>()) } finally { stopKoin() }
    verify(org.koin.dsl.koinApplication { withConfiguration<App>() })
    verify(org.koin.dsl.koinApplication(koinConfiguration<App>()))
    verify(org.koin.dsl.koinApplication { module<Network>(); module<Settings>() })
    verify(org.koin.dsl.koinApplication { modules(Network::class, Settings::class) })
    println("OK")
}
EOF
for mode in collected plain; do
    flags=()
    if [ "$mode" = plain ]; then flags=(-PplainApp); fi
    checkCase "entries-$mode" -PruntimeOnly ${flags[@]+"${flags[@]}"}
    checkCase "roots-$mode" ${flags[@]+"${flags[@]}"}
done

graph() {
    cat > "$app/Main.kt" <<EOF
package app
import lib.*
import org.koin.core.annotation.*
import org.koin.plugin.module.dsl.*
class Missing
class Service(val token: Token, val config: $1)
@Module(includes = [Network::class, Settings::class])
class Root { @Singleton fun service(t: Token, c: $1) = Service(t, c) }
@KoinApplication(modules = [Root::class]) object App
fun main() {
    val koin = koinApplication<App>().koin
    $2
    println("OK")
}
EOF
}
graph Config 'check(koin.get<Service>().token === koin.get<Token>())'
checkCase valid
checkCase valid-plain -PplainApp
graph Missing 'koin.get<Service>()'
for mode in collected plain; do
    flags=()
    if [ "$mode" = plain ]; then flags=(-PplainApp); fi
    if run "missing-$mode" :app:compileKotlin ${flags[@]+"${flags[@]}"} ||
        ! grep -q 'KOIN-D001.*app[.]Missing' "missing-$mode.log" || grep -q 'KOIN-W008' "missing-$mode.log"; then
        echo "FAIL missing-$mode"
        failures=$((failures+1))
    else
        echo "PASS missing-$mode"
    fi
done

cat > "$lib/Lib.kt" <<'EOF'
package lib
import org.koin.core.annotation.*
@Module interface Template { @Singleton fun value() = "value" }
EOF
cat > "$app/Main.kt" <<'EOF'
package app
class Impl : lib.Template
fun main() {
    check(Impl().value() == "value")
    check(lib.Template::class.java.declaredMethods.none { it.name.startsWith("__koinCollectModules") })
    println("OK")
}
EOF
checkCase interfaces -Pinterfaces

cat > "$lib/Lib.kt" <<'EOF'
package shop.cart
import org.koin.core.annotation.*
@Module class Leaf { @Singleton fun value() = "cart" }
@Module(includes = [Leaf::class]) class Di
EOF
cat > "$lib/Other.kt" <<'EOF'
package shop
import org.koin.core.annotation.*
@Module(includes = [shop.cart.Leaf::class]) class cart_Di
EOF
cat > "$app/Main.kt" <<'EOF'
package app
import org.koin.core.annotation.KoinApplication
import org.koin.plugin.module.dsl.koinApplication
@KoinApplication(modules = [shop.cart.Di::class, shop.cart_Di::class]) object App
fun main() {
    check(koinApplication<App>().koin.get<String>() == "cart")
    println("OK")
}
EOF
checkCase hints
if find lib/build/classes -iname '*dsl_hints*' | grep -q .; then
    echo "FAIL generated DSL hints"
    failures=$((failures+1))
fi

# 1,000 external roots plus one duplicate used to overflow the JVM Code attribute.
: > "$lib/Other.kt"
{
    echo 'package lib'
    echo 'import org.koin.core.annotation.*'
    echo 'class Token(val index: Int)'
    echo '@Module class M0 {'
    echo '    companion object { var created = 0 }'
    echo '    init { created++ }'
    echo '    @Singleton fun token() = Token(0)'
    echo '}'
    for ((i=1;i<1000;i++)); do
        echo "@Module class M$i { @Singleton fun token() = Token($i) }"
    done
} > "$lib/Lib.kt"
{
    echo 'package app'
    echo 'import lib.*'
    echo 'import org.koin.core.annotation.KoinApplication'
    echo 'import org.koin.plugin.module.dsl.koinApplication'
    printf '@KoinApplication(modules = ['
    for ((i=0;i<1000;i++)); do printf 'M%d::class, ' "$i"; done
    echo 'M0::class]) object App'
    echo 'fun main() {'
    echo '    check(koinApplication<App>().koin.get<Token>().index == 0)'
    echo '    check(M0.created == 2) // The standard list must retain both occurrences.'
    echo '    println("OK")'
    echo '}'
} > "$app/Main.kt"
checkCase many -PruntimeOnly
# Multiple starts in one method, each below the single-call cutoff. Reuse
# the external modules above and check the duplicate is constructed once per start.
{
    echo 'package app'
    echo 'import lib.*'
    echo 'import org.koin.core.annotation.*'
    echo 'import org.koin.plugin.module.dsl.koinApplication'
    for count in 400 250; do
        printf '@KoinApplication(modules = ['
        for ((i=0;i<count;i++)); do printf 'M%d::class, ' "$i"; done
        echo "M0::class]) object App$count"
    done
    printf '@Module(includes = ['
    for ((i=0;i<1000;i++)); do printf 'M%d::class, ' "$i"; done
    echo ']) class Agg'
    cat <<'EOF'
@KoinApplication(modules = [Agg::class]) object Aggregate
fun main() {
    check(koinApplication<App400>().koin.get<Token>().index == 0)
    check(koinApplication<App400>().koin.get<Token>().index == 0)
    check(koinApplication<App400>().koin.get<Token>().index == 0)
    check(koinApplication<App250>().koin.get<Token>().index == 0)
    check(koinApplication<App250>().koin.get<Token>().index == 0)
    check(koinApplication<App250>().koin.get<Token>().index == 0)
    check(koinApplication<App250>().koin.get<Token>().index == 0)
    check(M0.created == 7)
    check(koinApplication<Aggregate>().koin.get<Token>().index == 999)
    check(M0.created == 8)
    println("OK")
}
EOF
} > "$app/Main.kt"
checkCase repeated-starts-and-includes -PruntimeOnly

# The last module to define a type wins whichever side collects.
# Registration order without deduplication: Root, Left, Shared, Right, Deep, Shared.
cat > "$lib/Lib.kt" <<'EOF'
package lib
import org.koin.core.annotation.*
class Label(val from: String)
class Tail(val from: String)
@Module class Shared { @Singleton fun label() = Label("shared") }
@Module(includes = [Shared::class]) class Deep {
    @Singleton fun label() = Label("deep")
    @Singleton fun tail() = Tail("deep")
}
EOF
: > "$lib/Other.kt"
cat > "$app/Main.kt" <<'EOF'
package app
import lib.*
import org.koin.core.annotation.*
import org.koin.plugin.module.dsl.koinApplication
class Pair(val from: String)
@Module(includes = [Shared::class]) class Left {
    @Singleton fun label() = Label("left")
    @Singleton fun pair() = Pair("left")
}
@Module(includes = [Deep::class]) class Right {
    @Singleton fun label() = Label("right")
    @Singleton fun pair() = Pair("right")
}
@Module(includes = [Left::class, Right::class]) class Root {
    @Singleton fun tail() = Tail("root")
}
@KoinApplication(modules = [Root::class]) object App
fun main() {
    val koin = koinApplication<App>().koin
    val winners = listOf(koin.get<Label>().from, koin.get<Pair>().from, koin.get<Tail>().from)
    println(if (winners == listOf("shared", "right", "deep")) "OK" else "FAIL $winners")
}
EOF
checkCase winners-collected
checkCase winners-plain-lib -PplainLib
checkCase winners-plain-app -PplainApp
checkCase winners-plain -PplainLib -PplainApp

# An app is not recompiled when a library it calls is replaced by one whose collector
# changed kind or visibility. The call must fall back to module(), not fail to link.
linkage() {
    local name=$1 member=$2
    cat > "$lib/Lib.kt" <<'EOF'
package lib
import org.koin.core.annotation.*
class Token
@Module class Shared { @Singleton fun token() = Token() }
EOF
    : > "$lib/Other.kt"
    cat > "$app/Main.kt" <<'EOF'
package app
import org.koin.core.annotation.*
import org.koin.plugin.module.dsl.koinApplication
@Module(includes = [lib.Shared::class]) class Root
@KoinApplication(modules = [Root::class]) object App
fun main() {
    checkNotNull(koinApplication<App>().koin.getOrNull<lib.Token>())
    println("OK")
}
EOF
    rm -rf app/stale
    if ! run "$name-compiled" :app:classes -PruntimeOnly ||
        ! javap -p -cp lib/build/classes/kotlin/main lib.Shared | grep -q '__koinCollectModules'; then
        echo "FAIL $name (setup, see $work/$name-compiled.log)"
        failures=$((failures+1))
        return
    fi
    cp -R app/build/classes/kotlin/main app/stale
    cat > "$lib/Lib.kt" <<EOF
package lib
import org.koin.core.annotation.*
class Token
@Module class Shared {
    @Singleton fun token() = Token()
    $member
}
EOF
    if run "$name" :app:staleProbe -PplainLib -PruntimeOnly && grep -Fx "OK" "$name.log"; then
        echo "PASS $name"
    else
        echo "FAIL $name (see $work/$name.log)"
        failures=$((failures+1))
    fi
}
linkage linkage-static 'companion object { @JvmStatic fun __koinCollectModules(seen: MutableSet<String>, modules: MutableList<org.koin.core.module.Module>) {} }'
linkage linkage-private 'private fun __koinCollectModules(seen: MutableSet<String>, modules: MutableList<org.koin.core.module.Module>) {}'
linkage linkage-removed ''

# Without koin-core, a module with includes reports KOIN-A003, as without collection.
cat > "$lib/Lib.kt" <<'EOF'
package lib
import org.koin.core.annotation.*
@Module class Leaf
EOF
cat > "$app/Main.kt" <<'EOF'
package app
import org.koin.core.annotation.*
@Module(includes = [lib.Leaf::class]) class Root
EOF
if ! run missing-core :app:compileKotlin -PnoCore && grep -q 'KOIN-A003' missing-core.log && ! grep -q 'Function has no body' missing-core.log; then
    echo "PASS missing-core"
else
    echo "FAIL missing-core (see $work/missing-core.log)"
    failures=$((failures+1))
fi
test "$failures" -eq 0
