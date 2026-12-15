package com.staros.vr.web

/** A website that opens like an app in its own window. Its tile icon is the site's real icon. */
data class WebApp(
    val id: String,
    val nameAr: String,
    val nameEn: String,
    val url: String,
    /** Domain whose real icon is shown on the tile. */
    val iconDomain: String,
    /** Site only works with a desktop browser layout. */
    val desktop: Boolean = false,
    /** Cloud game: the gamepad goes straight to the page. */
    val game: Boolean = false,
    /** Official Android app to offer when the site refuses to play in a browser. */
    val appPackage: String? = null,
    /** Shown once before opening (e.g. WhatsApp's first link). */
    val noteAr: String? = null,
    val noteEn: String? = null,
) {
    fun name(lang: String) = if (lang == "ar") nameAr else nameEn
    fun note(lang: String) = if (lang == "ar") noteAr else noteEn
}

data class WebCategory(val id: String, val nameAr: String, val nameEn: String, val apps: List<WebApp>) {
    fun name(lang: String) = if (lang == "ar") nameAr else nameEn
}

object WebCatalog {
    val categories = listOf(
        WebCategory("social", "التواصل", "Social", listOf(
            WebApp("whatsapp", "واتساب", "WhatsApp", "https://web.whatsapp.com/", "web.whatsapp.com", desktop = true,
                appPackage = "com.whatsapp",
                noteAr = "أول مرة: اختر \"ربط برقم الهاتف\" واكتب الرمز في واتساب بجوالك (الإعدادات > الأجهزة المرتبطة). بعدها يفتح على طول.",
                noteEn = "First time: choose \"Link with phone number\" and enter the code in WhatsApp on your phone (Settings > Linked devices)."),
            WebApp("telegram", "تيليجرام", "Telegram", "https://web.telegram.org/k/", "telegram.org", appPackage = "org.telegram.messenger"),
            WebApp("snapchat", "سناب شات", "Snapchat", "https://web.snapchat.com/", "snapchat.com", desktop = true, appPackage = "com.snapchat.android"),
            WebApp("instagram", "إنستقرام", "Instagram", "https://www.instagram.com/", "instagram.com", appPackage = "com.instagram.android"),
            WebApp("x", "إكس", "X", "https://x.com/", "x.com", appPackage = "com.twitter.android"),
            WebApp("tiktok", "تيك توك", "TikTok", "https://www.tiktok.com/", "tiktok.com", appPackage = "com.zhiliaoapp.musically"),
            WebApp("facebook", "فيسبوك", "Facebook", "https://www.facebook.com/", "facebook.com", appPackage = "com.facebook.katana"),
            WebApp("messenger", "ماسنجر", "Messenger", "https://www.messenger.com/", "messenger.com", desktop = true, appPackage = "com.facebook.orca"),
            WebApp("discord", "ديسكورد", "Discord", "https://discord.com/app", "discord.com", desktop = true, appPackage = "com.discord"),
            WebApp("reddit", "ريديت", "Reddit", "https://www.reddit.com/", "reddit.com", appPackage = "com.reddit.frontpage"),
            WebApp("gmail", "جيميل", "Gmail", "https://mail.google.com/", "mail.google.com", appPackage = "com.google.android.gm"),
        )),
        WebCategory("video", "فيديو", "Video", listOf(
            WebApp("youtube", "يوتيوب", "YouTube", "https://m.youtube.com/", "youtube.com", appPackage = "com.google.android.youtube"),
            WebApp("twitch", "تويتش", "Twitch", "https://www.twitch.tv/", "twitch.tv", appPackage = "tv.twitch.android.app"),
            WebApp("kick", "كيك", "Kick", "https://kick.com/", "kick.com", appPackage = "com.kick.mobile"),
        )),
        WebCategory("movies", "أفلام ومسلسلات", "Movies & TV", listOf(
            WebApp("netflix", "نتفليكس", "Netflix", "https://www.netflix.com/", "netflix.com", desktop = true, appPackage = "com.netflix.mediaclient"),
            WebApp("shahid", "شاهد", "Shahid", "https://shahid.mbc.net/", "shahid.mbc.net", appPackage = "net.mbc.shahid"),
            WebApp("osn", "OSN+", "OSN+", "https://www.osnplus.com/", "osnplus.com", appPackage = "com.osn.go"),
            WebApp("disney", "ديزني+", "Disney+", "https://www.disneyplus.com/", "disneyplus.com", desktop = true, appPackage = "com.disney.disneyplus"),
            WebApp("prime", "برايم فيديو", "Prime Video", "https://www.primevideo.com/", "primevideo.com", desktop = true, appPackage = "com.amazon.avod.thirdpartyclient"),
            WebApp("crunchyroll", "كرانشي رول", "Crunchyroll", "https://www.crunchyroll.com/", "crunchyroll.com", desktop = true, appPackage = "com.crunchyroll.crunchyroid"),
            WebApp("appletv", "آبل تي في", "Apple TV", "https://tv.apple.com/", "tv.apple.com", desktop = true, appPackage = "com.apple.atve.androidtv.appletv"),
        )),
        WebCategory("music", "موسيقى", "Music", listOf(
            WebApp("spotify", "سبوتيفاي", "Spotify", "https://open.spotify.com/", "open.spotify.com", desktop = true, appPackage = "com.spotify.music"),
            WebApp("ytmusic", "يوتيوب ميوزك", "YouTube Music", "https://music.youtube.com/", "music.youtube.com", desktop = true, appPackage = "com.google.android.apps.youtube.music"),
            WebApp("soundcloud", "ساوند كلاود", "SoundCloud", "https://soundcloud.com/", "soundcloud.com", appPackage = "com.soundcloud.android"),
        )),
        WebCategory("tools", "أدوات", "Tools", listOf(
            WebApp("google", "قوقل", "Google", "https://www.google.com/", "google.com"),
            WebApp("translate", "الترجمة", "Translate", "https://translate.google.com/", "translate.google.com"),
            WebApp("maps", "الخرائط", "Maps", "https://www.google.com/maps", "maps.google.com"),
            WebApp("wikipedia", "ويكيبيديا", "Wikipedia", "https://ar.wikipedia.org/", "wikipedia.org"),
            WebApp("chatgpt", "ChatGPT", "ChatGPT", "https://chatgpt.com/", "chatgpt.com"),
            WebApp("weather", "الطقس", "Weather", "https://weather.com/ar-SA/", "weather.com"),
        )),
        WebCategory("shopping", "تسوق", "Shopping", listOf(
            WebApp("amazon", "أمازون", "Amazon", "https://www.amazon.sa/", "amazon.sa"),
            WebApp("noon", "نون", "noon", "https://www.noon.com/saudi-ar/", "noon.com"),
            WebApp("haraj", "حراج", "Haraj", "https://haraj.com.sa/", "haraj.com.sa"),
            WebApp("aliexpress", "علي إكسبرس", "AliExpress", "https://www.aliexpress.com/", "aliexpress.com"),
        )),
        WebCategory("games", "ألعاب", "Games", listOf(
            WebApp("xbox", "إكس بوكس (سحابي)", "Xbox Cloud", "https://www.xbox.com/play", "xbox.com", desktop = true, game = true,
                noteAr = "يحتاج اشتراك Game Pass Ultimate ويد تحكم. اضغط على شاشة الجوال (زر النظارة) عشان تطلع من وضع اللعب.",
                noteEn = "Needs Game Pass Ultimate and a controller. Tap the phone screen (headset button) to leave play mode."),
            WebApp("chess", "Chess.com", "Chess.com", "https://www.chess.com/", "chess.com"),
        )),
        WebCategory("news", "أخبار ورياضة", "News & Sports", listOf(
            WebApp("alarabiya", "العربية", "Al Arabiya", "https://www.alarabiya.net/", "alarabiya.net"),
            WebApp("aljazeera", "الجزيرة", "Al Jazeera", "https://www.aljazeera.net/", "aljazeera.net"),
            WebApp("skynews", "سكاي نيوز عربية", "Sky News Arabia", "https://www.skynewsarabia.com/", "skynewsarabia.com"),
            WebApp("bbcarabic", "بي بي سي عربي", "BBC Arabic", "https://www.bbc.com/arabic", "bbc.com"),
            WebApp("kooora", "كووورة", "Kooora", "https://www.kooora.com/", "kooora.com"),
            WebApp("espn", "ESPN", "ESPN", "https://www.espn.com/", "espn.com"),
        )),
    )

    val all get() = categories.flatMap { it.apps }
    fun byId(id: String) = all.firstOrNull { it.id == id }
}
