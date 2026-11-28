// Módulo JVM puro (sem Android): cliente FTP e fila de transferências.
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
    description = "Executa os testes do módulo ftp (FTP)."
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("app.x360pocket.ftp.FtpSelfTest")
}
tasks.named("check") { dependsOn(selfTest) }
