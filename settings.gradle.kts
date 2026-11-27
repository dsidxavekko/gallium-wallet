pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Trust Wallet Core is only published to GitHub Packages, which needs a token even for public
        // packages. Locally: gpr.user / gpr.key in ~/.gradle/gradle.properties. CI: GPR_USER / GPR_KEY env.
        maven {
            url = uri("https://maven.pkg.github.com/trustwallet/wallet-core")
            credentials {
                username = providers.gradleProperty("gpr.user").orElse(providers.environmentVariable("GPR_USER")).orNull
                password = providers.gradleProperty("gpr.key").orElse(providers.environmentVariable("GPR_KEY")).orNull
            }
            content { includeGroup("com.trustwallet") }
        }
    }
}

rootProject.name = "gallium-wallet"

include(":app")
include(":core:ui")
include(":core:crypto")
include(":core:data")
include(":core:chain")
include(":core:screenshot-testing")
include(":core:fuzz-testing")
include(":core:scan")
include(":core:nfc")
include(":feature:home")
include(":feature:onboarding")
include(":feature:lock")
include(":feature:receive")
include(":feature:send")
include(":feature:permissions")
include(":feature:backup")
include(":feature:settings")
include(":feature:contacts")
include(":feature:history")
include(":feature:tutorial")
include(":feature:tokens")
include(":feature:swap")
include(":feature:split")
include(":feature:glossary")
include(":feature:access")
