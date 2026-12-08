pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Official k2-fsa/sherpa-onnx prebuilt Android AAR (Apache-2.0) for Parakeet/Whisper/Moonshine/SenseVoice
        ivy {
            url = uri("https://github.com/k2-fsa/sherpa-onnx/releases/download")
            patternLayout {
                artifact("v[revision]/[module]-[revision].[ext]")
            }
            metadataSources {
                artifact()
            }
            content {
                includeGroup("com.k2fsa.sherpa")
            }
        }
    }
}

rootProject.name = "Saynudge"
include(":app")
