plugins {
    application
}

java {
    toolchain { languageVersion = JavaLanguageVersion.of(25) }
}
tasks.withType<JavaCompile>().configureEach {
    options.release = 25
}

dependencies {
    implementation(project(":core"))
    // java-gi 0.13.x = GNOME 48 / GTK 4.18, matching Debian 13.
    implementation("org.java-gi:gtk:0.13.1")
}

application {
    mainClass = "io.github.anabelle2001.linoleum.gtk.Main"
    applicationName = "linoleum"
    applicationDefaultJvmArgs = listOf("--enable-native-access=ALL-UNNAMED")
}
