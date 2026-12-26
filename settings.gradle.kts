pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
}
rootProject.name = "Nova"
include(":app")
// Only for her big exam on GitHub (-Ppractice).
if (startParameter.projectProperties.containsKey("practice")) include(":practice")
