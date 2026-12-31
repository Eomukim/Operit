pluginManagement {
    repositories {
        google()
        // Maven Central mirrors first: repo.maven.apache.org answers shared CI IPs with HTTP 429.
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/"); name = "MavenCentralGoogleMirror" }
        maven { url = uri("https://maven.aliyun.com/repository/public"); name = "AliyunPublicMirror" }
        gradlePluginPortal()
        mavenCentral()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/"); name = "MavenCentralGoogleMirror" }
        maven { url = uri("https://maven.aliyun.com/repository/public"); name = "AliyunPublicMirror" }
        mavenCentral()
        maven { url = uri("https://jitpack.io") }
        maven { url = uri("https://dl.bintray.com/rikkaw/Shizuku") }
        maven { url = uri("https://api.xposed.info/") }
        maven { url = uri("https://oss.sonatype.org/content/repositories/snapshots") }
    }
}

rootProject.name = "Operit"
include(":app")
include(":dragonbones")
project(":dragonbones").projectDir = file("avator/dragonbones")
include(":terminal")
include(":mnn")
project(":mnn").projectDir = file("llm/mnn")
include(":llama")
project(":llama").projectDir = file("llm/llama")
include(":mmd")
project(":mmd").projectDir = file("avator/mmd")
include(":fbx")
project(":fbx").projectDir = file("avator/fbx")
include(":showerclient")
include(":quickjs")
