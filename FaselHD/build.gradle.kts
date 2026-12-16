version = 16

cloudstream {
    language = "ar"
    authors = listOf("elhaoy8474-png")
    description = "FaselHD v15 - resilient search parsing and redirect-aware WordPress live search, shared Cloudflare session and multi-server WebView playback"
    status = 3
    tvTypes = listOf("Movie", "TvSeries", "Anime", "AsianDrama")
    iconUrl = "https://static.faselhdcdn.com/wp-content/uploads/2022/06/logo-1.png"
}

dependencies {
    implementation("org.jspecify:jspecify:1.0.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.1")
    testImplementation("junit:junit:4.13.2")
}
