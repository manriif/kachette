/**
 * Copyright (C) 2026 Maanrifa Bacar Ali
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */
import org.jetbrains.kotlin.gradle.plugin.KotlinCompilation
import org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType
import org.jetbrains.kotlin.konan.target.HostManager

plugins {
    alias(libs.plugins.kotlinx.benchmark)
    alias(konventionsLibs.plugins.kmp)
}

local {
    name = "Kachette Benchmarks"
    description = "Measures the caches of Kachette, Caffeine and cache4k."
}

val nativeBenchmark = tasks.register("nativeBenchmark") {
    group = "benchmark"
    description = "Runs the native benchmarks on the target of this machine"
}

kotlin {
    jvmTargets()
    val nativeTargets = nativeTargets()

    compilerOptions {
        optIn.add("kotlin.concurrent.atomics.ExperimentalAtomicApi")
    }

    sourceSets {
        commonMain.dependencies {
            implementation(projects.kachette)
        }

        jvmMain.dependencies {
            implementation(libs.cache4k)
            implementation(libs.caffeine)
            implementation(libs.kotlinx.benchmarkRuntime)
        }

        nativeMain.dependencies {
            implementation(libs.koncurrent)
        }
    }

    // The native benchmarks run on the machine that builds them, so only its target has their
    // program
    nativeTargets.filter { it.konanTarget == HostManager.host }.forEach { target ->
        target.binaries.executable(listOf(NativeBuildType.RELEASE)) {
            entryPoint = "kachette.benchmarks.main"

            val run = runTaskProvider

            if (run != null) {
                nativeBenchmark.configure { dependsOn(run) }
            }
        }
    }
}

tasks.register<JavaExec>("jvmFootprint") {
    group = "benchmark"
    description = "Prints the memory that each cache holds for an entry"

    val main = kotlin.jvm().compilations.getByName(KotlinCompilation.MAIN_COMPILATION_NAME)

    classpath(main.output.allOutputs, main.runtimeDependencyFiles)
    mainClass = "kachette.benchmarks.FootprintKt"
}

benchmark {
    targets {
        register("jvm")
    }

    configurations {
        named("main") {
            warmups = 3
            iterations = 5
            iterationTime = 2
            iterationTimeUnit = "s"
            mode = "thrpt"
            outputTimeUnit = "s"

            // A JVM draws the speed of its writes when it starts, so each figure needs several
            advanced("jvmForks", 5)

            // Not Caffeine with its upkeep on the calling threads. When several threads write at
            // full speed, some of them wait for its lock for more than 30 s.
            param(
                "implementation",
                "Lru",
                "Sieve",
                "Lfu",
                "Fifo",
                "Lifo",
                "Mru",
                "Expiring",
                "Caffeine",
                "CaffeineExpiring",
                "Cache4k",
            )
        }

        // Caffeine with its upkeep on the calling thread, where it does the same work as the
        // caches of Kachette on the measured thread
        register("sameThread") {
            warmups = 3
            iterations = 5
            iterationTime = 2
            iterationTimeUnit = "s"
            mode = "thrpt"
            outputTimeUnit = "s"
            advanced("jvmForks", 5)
            include("Cache1ThreadBenchmark")
            param("implementation", "CaffeineSameThread")
        }

        // A quick look at 1 and 8 threads, too short to publish
        register("smoke") {
            warmups = 2
            iterations = 2
            iterationTime = 500
            iterationTimeUnit = "ms"
            mode = "thrpt"
            outputTimeUnit = "s"
            include("Cache1ThreadBenchmark")
            include("Cache8ThreadsBenchmark")

            // Not cache4k, whose threads keep each of its runs from ending for 30 s, nor Caffeine
            // with its upkeep on the calling threads
            param(
                "implementation",
                "Lru",
                "Sieve",
                "Lfu",
                "Fifo",
                "Lifo",
                "Mru",
                "Expiring",
                "Caffeine",
            )
        }
    }
}
