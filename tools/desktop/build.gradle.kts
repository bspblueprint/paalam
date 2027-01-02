plugins {
    kotlin("jvm") version "1.9.22"
    id("org.jetbrains.compose") version "1.5.12"
}

kotlin { jvmToolchain(21) }

sourceSets {
    main {
        kotlin.srcDir("../../core/src/main/kotlin")
        kotlin.srcDir("../../ui/src/main/kotlin")
    }
    test { kotlin.srcDir("../../core/src/test/kotlin") }
    create("demo") {
        kotlin.srcDir("demo")
        compileClasspath += main.get().output
        runtimeClasspath += main.get().output
    }
    // Type-checks the Android code against the Android classes that Robolectric publishes on Maven Central.
    create("android") {
        kotlin.srcDir("../../app/src/main/kotlin")
        kotlin.srcDir("../../app/src/androidTest/kotlin")
        kotlin.srcDir("stubs")
        // These need the Media3 libraries and the newest Android, which only the real build has.
        kotlin.exclude("**/media/PlayerActivity.kt", "**/media/Shrinker.kt", "**/media/ShrinkService.kt")
        compileClasspath += main.get().output
    }
    create("shots") {
        kotlin.srcDir("shots")
        compileClasspath += main.get().output
        runtimeClasspath += main.get().output
    }
}

dependencies {
    implementation("commons-net:commons-net:3.11.1")
    implementation("org.apache.ftpserver:ftpserver-core:1.2.1")
    // Windows, Samba and NAS shares (SMB 2 and 3), SSH file transfer, and NFS version 3.
    implementation("eu.agno3.jcifs:jcifs-ng:2.1.10")
    implementation("com.github.mwiede:jsch:2.28.3")
    implementation("com.emc.ecs:nfs-client:1.1.0")
    implementation("org.bouncycastle:bcprov-jdk18on:1.82")
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    testImplementation("junit:junit:4.13.2")
    testRuntimeOnly("org.slf4j:slf4j-nop:1.7.36")
}

configurations["demoImplementation"].extendsFrom(configurations["implementation"])
configurations["shotsImplementation"].extendsFrom(configurations["implementation"])
configurations["androidImplementation"].extendsFrom(configurations["implementation"])
dependencies {
    "androidCompileOnly"("org.robolectric:android-all:14-robolectric-10818077")
    "androidImplementation"("junit:junit:4.13.2")
}
dependencies { "demoImplementation"("org.slf4j:slf4j-nop:1.7.36") }

tasks.test { testLogging { events("failed"); showExceptions = true; exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL } }
tasks.register("demoClasspath") { dependsOn("demoClasses"); doLast { println(sourceSets["demo"].runtimeClasspath.asPath) } }
tasks.register<JavaExec>("shots") {
    classpath = sourceSets["shots"].runtimeClasspath
    mainClass.set("com.bspblueprint.paalam.shots.ShotsKt")
    args(layout.buildDirectory.dir("shots").get().asFile.path)
}
