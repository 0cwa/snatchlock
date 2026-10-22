plugins {
    kotlin("jvm")
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    api("org.luaj:luaj-jse:3.0.1") // Lua model engine lives here
    testImplementation(kotlin("test"))
}

tasks.test {
    useJUnitPlatform()
}
