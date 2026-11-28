// Módulo JVM puro (sem Android): leitura de metadados STFS, varredura e transferência de conteúdo.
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
    description = "Executa os testes do módulo content (STFS/varredura/transferência)."
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("app.x360pocket.content.ContentSelfTest")
}
tasks.named("check") { dependsOn(selfTest) }
