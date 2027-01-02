plugins {
    id("org.jetbrains.kotlin.jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach { kotlinOptions.jvmTarget = "17" }

dependencies {
    api("commons-net:commons-net:3.11.1")
    api("org.apache.ftpserver:ftpserver-core:1.2.1")
    // Windows, Samba and NAS shares (SMB 2 and 3), SSH file transfer, and NFS version 3.
    api("eu.agno3.jcifs:jcifs-ng:2.1.10")
    api("com.github.mwiede:jsch:2.28.3")
    api("com.emc.ecs:nfs-client:1.1.0")
    api("org.bouncycastle:bcprov-jdk18on:1.82")
    testImplementation("junit:junit:4.13.2")
    testRuntimeOnly("org.slf4j:slf4j-nop:1.7.36")
}

tasks.test { testLogging { events("passed", "skipped", "failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL } }
