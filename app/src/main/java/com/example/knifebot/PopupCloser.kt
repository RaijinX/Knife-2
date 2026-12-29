package com.example.knifebot

object PopupCloser {
    private val closeList = WordList { Settings.closeWords }
    private val blockList = WordList { Settings.blockedWords }

    // every way an X close button can be read by text recognition
    private val xGlyphs = setOf(
        "x", "\u00D7", "\u2715", "\u2716", "\u2717", "\u2718", "\u2573", "\u2A09", "\u2A2F",
        "\u274C", "\u274E", "\u2297", "\u24CD", "\u24E7"
    )
    private const val ARROWS_ONLY = ">\u00BB\u203A\u25B6\u25B8\u25BA\u25B7\u23E9\u23ED\u23F5\u279C\u27A4"
    private const val BARS = "|\u2502\u2503\u23F8"
    private val lastResortWords = setOf(
        "done", "back", "continue", "ok", "okay", "got it", "resume", "return", "no", "next",
        "hide", "collapse", "continue playing", "tap to continue", "skip", "close"
    )
    // Screen names that ad networks use: Google (AdActivity), AppLovin, Unity Ads, ironSource, Vungle/Liftoff, Chartboost,
    // Mintegral, Pangle/ByteDance, InMobi, AdColony, Fyber, Tapjoy, Meta Audience Network, StartApp, Yandex, myTarget and more.
    private val adClass = Regex(
        "(?i)(\\.ads?\\.|adactivity|adunit|interstitial|reward|applovin|maxad|fullscreenad|vungle|liftoff|ironsource|" +
            "controlleractivity|chartboost|cbimpression|mintegral|mbridge|inmobi|adcolony|fyber|inneractive|pangle|" +
            "bytedance|openadsdk|ttfullscreen|ttreward|tapjoy|tjadunit|audiencenetwork|startapp|overlayactivity|" +
            "mytarget|yandexads|ogury|bigo|hyprmx|digitalturbine|moloco|smaato|criteo|mopub|admob|unityads|" +
            "fullscreencontent|videoplayer|adview|adwebview|playable|customtab)")

    // Skip and close words in other languages. Each group is skip, close, dismiss.
    private val worldWords = setOf(
        "omitir", "saltar", "cerrar", "cerrar anuncio", "omitir anuncio", "saltar anuncio", "ahora no", "no, gracias",
        "passer", "ignorer", "fermer", "passer la pub", "pas maintenant", "non merci",
        "\u00FCberspringen", "schlie\u00DFen", "schliessen", "werbung \u00FCberspringen", "nicht jetzt", "nein danke",
        "pular", "fechar", "pular an\u00FAncio", "agora n\u00E3o", "n\u00E3o, obrigado",
        "salta", "chiudi", "salta annuncio", "non ora", "no grazie",
        "\u043F\u0440\u043E\u043F\u0443\u0441\u0442\u0438\u0442\u044C", "\u0437\u0430\u043A\u0440\u044B\u0442\u044C",
        "atla", "kapat", "overslaan", "sluiten"
    )
    private val cjkWords = listOf(
        "\u8DF3\u8FC7", "\u8DF3\u904E", "\u5173\u95ED", "\u95DC\u9589",
        "\u30B9\u30AD\u30C3\u30D7", "\u9589\u3058\u308B", "\uAC74\uB108\uB6F0\uAE30", "\uB2EB\uAE30",
        "\u062A\u062E\u0637\u064A", "\u0625\u063A\u0644\u0627\u0642"
    )
    // Fixed phrases ad screens use for their exit button.
    private val adPhrases = setOf(
        "skip ad", "skip ads", "skip video", "skip advertisement", "skip intro", "skip >", "skip >>", "skip |>",
        "close ad", "close ads", "close advertisement", "close button", "advertisement close button", "ad close",
        "dismiss ad", "remind me later", "ask me later", "not now", "no thanks", "no, thanks",
        "continue to app", "continue to game", "continue to video", "resume game", "return to game",
        "back to game", "back to app", "continue without ads", "close offer", "close this"
    )
    // Words that mean buying or installing, in other languages too. A button with one of these is never pressed.
    private val worldBlock = setOf(
        "open", "get it now", "get it", "book now", "shop now", "learn more", "sign up", "watch", "order now", "apply now",
        "visit", "try now", "play now", "see more", "buy now", "download now", "read more", "contact us", "call now",
        "instalar", "abrir", "comprar", "descargar", "actualizar", "gratis", "suscribirse",
        "installer", "ouvrir", "acheter", "t\u00E9l\u00E9charger", "installieren", "\u00F6ffnen", "kaufen",
        "herunterladen", "abonnieren", "baixar", "assinar", "instalar agora", "scarica", "acquista", "installa",
        "\u5B89\u88C5", "\u6253\u5F00", "\u4E0B\u8F7D", "\u8D2D\u4E70",
        "\u30A4\u30F3\u30B9\u30C8\u30FC\u30EB", "\u8A2D\uCE58", "\u0443\u0441\u0442\u0430\u043D\u043E\u0432\u0438\u0442\u044C",
        "\u043E\u0442\u043A\u0440\u044B\u0442\u044C", "\u043A\u0443\u043F\u0438\u0442\u044C"
    )
    private val closeId = Regex("(?i)(close|skip|dismiss|cross|exit|btn_?x|iv_?x|x_?btn|x_?button|xbutton|ad_?x)")
    private val notButtonId = Regex("(?i)(countdown|count_down|timer|progress|remaining|seconds|reward_?text|label|title)")
    private val coreWords = setOf("close", "skip", "dismiss", "cancel")

    fun isXGlyph(raw: String): Boolean {
        val t = raw.trim().trim('[', ']', '(', ')', ' ').lowercase()
        return t in xGlyphs
    }

    // Skip-style arrows in any mix: >>  >|  |>  >>|  |>>  \u00BB  \u25B6\u25B6  \u23ED ...
    // Text recognition often reads the bar as I, l, 1 or !, so those count as a bar next to an arrow.
    fun isDoubleArrow(raw: String): Boolean {
        val t = raw.replace(" ", "")
        if (t.isEmpty() || t.length > 6) return false
        val arrows = t.count { it in ARROWS_ONLY }
        if (arrows == 0) return false
        val ok = t.all { it in ARROWS_ONLY || it in BARS || it in "Iil1!" }
        if (!ok) return false
        if (t.contains('\u00BB') || t.contains('\u23E9') || t.contains('\u23ED')) return true
        val bars = t.count { it in BARS || it in "Iil1!" }
        return arrows >= 2 || (arrows == 1 && bars >= 1)
    }

    // The Play Store, named on the ad: "Google Play" or "Play Store".
    fun isPlayWord(raw: String): Boolean {
        val t = raw.lowercase().replace(Regex("\\s+"), " ")
        return t.contains("google play") || t.contains("play store") || t.contains("playstore")
    }

    // A pause button with a line, in any mix: ||  II  II|  \u275A\u275A  \u23F8  \u23F8|  Text recognition reads the bars as I, l, 1 or !.
    fun isPauseLine(raw: String): Boolean {
        val t = raw.replace(" ", "")
        if (t.isEmpty() || t.length > 6) return false
        val strong = "\u2016\u275A\u2759\u2758\u25AE\u23F8"
        if (!t.all { it in BARS || it in strong || it in "Iil1!" }) return false
        val strongCount = t.count { it in strong }
        val bars = t.count { it in BARS || it in "Iil1!" }
        return strongCount >= 1 || bars >= 2
    }

    // Either skip-style symbol that the Play Store ads use.
    fun isPlaySymbol(raw: String) = isPauseLine(raw) || isDoubleArrow(raw)

    // True for the names ad screens usually have, so a new screen inside the game can be told from an ad.
    fun isAdClass(cls: String) = adClass.containsMatchIn(cls)

    // 0 = the best kind of exit button, 1 = a weaker one, 99 = not an exit button. Used by the last resort.
    fun exitRank(raw: String): Int {
        val t = raw.trim().lowercase()
        if (t.isEmpty() || t.length > 25 || isBlocked(t)) return 99
        if (isXGlyph(t) || isDoubleArrow(t) || isCloseText(t)) return 0
        if (t in lastResortWords) return 1
        return 99
    }

    // A view id such as com.game:id/btn_close or skip_button, set by the ad network.
    fun isCloseId(id: String): Boolean {
        val name = id.substringAfter('/')
        return closeId.containsMatchIn(name) && !notButtonId.containsMatchIn(name)
    }

    fun isBlocked(raw: String): Boolean {
        val t = raw.trim().lowercase()
        if (worldBlock.any { t == it || t.startsWith(it + " ") }) return true
        val parts = t.split(" ", ",", ".", "!")
        return blockList.items().any { if (it.contains(' ')) t.contains(it) else it in parts }
    }

    fun isCloseText(raw: String): Boolean {
        val t = raw.trim().lowercase()
        if (t.isEmpty() || t.length > 25) return false
        if (isBlocked(t)) return false
        if (isXGlyph(t) || isDoubleArrow(t)) return true
        if (t in closeList.items() || t in adPhrases || t in worldWords) return true
        if (t.length <= 8 && cjkWords.any { t.contains(it) }) return true
        val words = t.split(" ", ",", ".", "!", ">", "\u00BB", "|").filter { it.isNotEmpty() }
        if (words.isEmpty()) return false
        if (words.size <= 4 && words[0] in coreWords) return true
        return words.size <= 3 && words.any { it in coreWords }
    }
}
