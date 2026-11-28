// Módulo JVM puro (sem Android): fila de transferências, endpoints local e FTP.
plugins {
    `java-library`
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    api(project(":ftp"))
}

// O servidor FTP falso (e os testes) do módulo :ftp são reaproveitados nos testes do adaptador FTP.
sourceSets["test"].java.srcDir("../ftp/src/test/java")

// Testes sem JUnit (classe com main). Também executáveis por tools/run-jvm-tests.sh, sem Gradle.
tasks.named<Test>("test") { enabled = false }

val selfTest = tasks.register<JavaExec>("selfTest") {
    group = "verification"
    description = "Executa os testes do módulo transfer (fila + adaptador FTP)."
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("app.x360pocket.transfer.AllTransferTests")
}
tasks.named("check") { dependsOn(selfTest) }
