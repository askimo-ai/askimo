/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.run.jvm

/** Message keys of the reasons a JVM target can't run. The texts live in the app's `i18n/messages*.properties`. */
object JvmRunMessages {
    /** {0}: the file name. The file isn't under `src/<source set>/`. */
    const val UNKNOWN_SOURCE_SET = "run.unavailable.jvm.unknownSourceSet"

    /** {0}: the file name. Tests in `src/main`, which the build compiles but never runs as tests. */
    const val TESTS_IN_MAIN = "run.unavailable.jvm.testsInMain"

    /** {0}: the source set. Tests for a Kotlin Multiplatform target that doesn't run on the JVM. */
    const val NON_JVM_TESTS = "run.unavailable.jvm.nonJvmTests"

    /** {0}: the source set. A main in a Kotlin Multiplatform source set that doesn't run on the JVM. */
    const val NON_JVM_MAIN = "run.unavailable.jvm.nonJvmMain"

    /** {0}: the source set. Android instrumented tests, which need a device. */
    const val ANDROID_TEST = "run.unavailable.jvm.androidTest"

    /** An Android app's main, which Android Studio runs on a device. */
    const val ANDROID_APP = "run.unavailable.jvm.androidApp"

    val all: Set<String> = setOf(UNKNOWN_SOURCE_SET, TESTS_IN_MAIN, NON_JVM_TESTS, NON_JVM_MAIN, ANDROID_TEST, ANDROID_APP)
}
