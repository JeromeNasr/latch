pluginManagement {
    repositories {
        google { content { includeGroupByRegex("com\\.android.*"); includeGroupByRegex("com\\.google\\.(android|testing).*"); includeGroupByRegex("androidx.*") } }
        maven("https://repo1.maven.org/maven2")
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        google { content { includeGroupByRegex("com\\.android.*"); includeGroupByRegex("com\\.google\\.(android|testing).*"); includeGroupByRegex("androidx.*") } }
        maven("https://repo1.maven.org/maven2")
    }
}
rootProject.name = "latch"
include(":engine", ":app")
