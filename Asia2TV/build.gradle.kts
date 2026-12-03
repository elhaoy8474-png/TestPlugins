version = 3

cloudstream {
    language = "ar"
    authors = listOf("elhaoy8474-png")
    description = "Asia2TV - المسلسلات والأفلام والبرامج الآسيوية"
    status = 1
    tvTypes = listOf("TvSeries", "Movie", "Anime")
    iconUrl = "https://www.asia2tv.com/favicon.ico"
}

dependencies {
    // CloudStream provides coroutines at runtime; this exposes their API to the plugin compiler.
    compileOnly("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
}
