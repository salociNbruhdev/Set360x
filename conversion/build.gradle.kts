// Módulo JVM puro (sem Android): leitor XDVDFS e extração. Testável em qualquer JVM.
plugins {
    `java-library`
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

// Testes sem JUnit (classe com main). Também executáveis por tools/run-jvm-tests.sh, sem Gradle.
tasks.named<Test>("test") { enabled = false }

val selfTest = tasks.register<JavaExec>("selfTest") {
    group = "verification"
    description = "Executa os testes do módulo conversion (XDVDFS)."
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("app.x360pocket.conversion.xdvdfs.XdvdfsSelfTest")
}
tasks.named("check") { dependsOn(selfTest) }
