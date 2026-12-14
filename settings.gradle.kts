pluginManagement {
    repositories {
        google()
        gradlePluginPortal()
        mavenCentral()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "SmartWimbox"

// Wimb0x (git submodule, tidak diubah). Library tidak punya group Maven, jadi koordinat
// "tik.foundation:wimb0x" disubstitusi ke proyek root build itu (PRD §16.1).
includeBuild("libs/Wimb0x") {
    dependencySubstitution {
        substitute(module("tik.foundation:wimb0x")).using(project(":"))
    }
}

include(":app")
