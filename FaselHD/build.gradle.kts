version = 17

cloudstream {
    language = "ar"
    authors = listOf("elhaoy8474-png")
    description = "FaselHD v17 - persistent Cloudflare-aware WebView session, bounded HTTP fallback, resilient WordPress live search and clean Arabic titles"
    status = 3
    tvTypes = listOf("Movie", "TvSeries", "Anime", "AsianDrama")
    iconUrl = "https://static.faselhdcdn.com/wp-content/uploads/2022/06/logo-1.png"
}

dependencies {
    implementation("org.jspecify:jspecify:1.0.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.1")
    testImplementation("junit:junit:4.13.2")
}
