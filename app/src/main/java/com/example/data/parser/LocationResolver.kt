package com.example.data.parser

data class ResolvedLocation(
    val code: String, // ISO 3166-1 alpha-2 or "UNKNOWN"
    val nameEn: String,
    val nameFa: String,
    val flagEmoji: String,
) {
    companion object {
        val UNKNOWN = ResolvedLocation(
            code = "UNKNOWN",
            nameEn = "Unknown",
            nameFa = "نامشخص",
            flagEmoji = "",
        )
    }
}

/**
 * Derives location strictly from flag emojis or explicit country names/tokens present in the
 * config remark. Never invents or guesses locations when absent.
 */
object LocationResolver {
    private data class CountryEntry(
        val code: String,
        val nameEn: String,
        val nameFa: String,
        val aliases: List<String>,
    )

    private val countries: List<CountryEntry> = listOf(
        CountryEntry("DE", "Germany", "آلمان", listOf("germany", "deutschland", "frankfurt", "berlin", "munich", "آلمان")),
        CountryEntry("NL", "Netherlands", "هلند", listOf("netherlands", "holland", "amsterdam", "rotterdam", "هلند")),
        CountryEntry("US", "United States", "آمریکا", listOf("united states", "usa", "america", "new york", "los angeles", "dallas", "chicago", "miami", "seattle", "ashburn", "silicon valley", "آمریکا", "ایالات متحده")),
        CountryEntry("GB", "United Kingdom", "بریتانیا", listOf("united kingdom", "great britain", "britain", "england", "london", "manchester", "انگلیس", "بریتانیا")),
        CountryEntry("FR", "France", "فرانسه", listOf("france", "paris", "marseille", "strasbourg", "فرانسه")),
        CountryEntry("FI", "Finland", "فنلاند", listOf("finland", "helsinki", "فنلاند")),
        CountryEntry("SE", "Sweden", "سوئد", listOf("sweden", "stockholm", "سوئد")),
        CountryEntry("CH", "Switzerland", "سوئیس", listOf("switzerland", "zurich", "geneva", "سوئیس")),
        CountryEntry("TR", "Turkey", "ترکیه", listOf("turkey", "türkiye", "turkiye", "istanbul", "ankara", "ترکیه")),
        CountryEntry("CA", "Canada", "کانادا", listOf("canada", "toronto", "montreal", "vancouver", "کانادا")),
        CountryEntry("SG", "Singapore", "سنگاپور", listOf("singapore", "سنگاپور")),
        CountryEntry("JP", "Japan", "ژاپن", listOf("japan", "tokyo", "osaka", "ژاپن")),
        CountryEntry("KR", "South Korea", "کره جنوبی", listOf("south korea", "korea", "seoul", "کره جنوبی", "کره")),
        CountryEntry("AE", "UAE", "امارات", listOf("united arab emirates", "uae", "dubai", "abu dhabi", "امارات", "دبی")),
        CountryEntry("PL", "Poland", "لهستان", listOf("poland", "warsaw", "لهستان")),
        CountryEntry("IT", "Italy", "ایتالیا", listOf("italy", "milan", "rome", "ایتالیا")),
        CountryEntry("ES", "Spain", "اسپانیا", listOf("spain", "madrid", "barcelona", "اسپانیا")),
        CountryEntry("AT", "Austria", "اتریش", listOf("austria", "vienna", "اتریش")),
        CountryEntry("BE", "Belgium", "بلژیک", listOf("belgium", "brussels", "بلژیک")),
        CountryEntry("NO", "Norway", "نروژ", listOf("norway", "oslo", "نروژ")),
        CountryEntry("DK", "Denmark", "دانمارک", listOf("denmark", "copenhagen", "دانمارک")),
        CountryEntry("IE", "Ireland", "ایرلند", listOf("ireland", "dublin", "ایرلند")),
        CountryEntry("CZ", "Czechia", "چک", listOf("czech", "czechia", "prague", "چک")),
        CountryEntry("RO", "Romania", "رومانی", listOf("romania", "bucharest", "رومانی")),
        CountryEntry("HU", "Hungary", "مجارستان", listOf("hungary", "budapest", "مجارستان")),
        CountryEntry("BG", "Bulgaria", "بلغارستان", listOf("bulgaria", "sofia", "بلغارستان")),
        CountryEntry("LV", "Latvia", "لتونی", listOf("latvia", "riga", "لتونی")),
        CountryEntry("LT", "Lithuania", "لیتوانی", listOf("lithuania", "vilnius", "لیتوانی")),
        CountryEntry("EE", "Estonia", "استونی", listOf("estonia", "tallinn", "استونی")),
        CountryEntry("UA", "Ukraine", "اوکراین", listOf("ukraine", "kyiv", "kiev", "اوکراین")),
        CountryEntry("RU", "Russia", "روسیه", listOf("russia", "moscow", "روسیه")),
        CountryEntry("IR", "Iran", "ایران", listOf("iran", "tehran", "ایران")),
        CountryEntry("AM", "Armenia", "ارمنستان", listOf("armenia", "yerevan", "ارمنستان")),
        CountryEntry("GE", "Georgia", "گرجستان", listOf("georgia", "tbilisi", "گرجستان")),
        CountryEntry("AZ", "Azerbaijan", "آذربایجان", listOf("azerbaijan", "baku", "آذربایجان")),
        CountryEntry("HK", "Hong Kong", "هنگ کنگ", listOf("hong kong", "hongkong", "هنگ کنگ")),
        CountryEntry("TW", "Taiwan", "تایوان", listOf("taiwan", "taipei", "تایوان")),
        CountryEntry("IN", "India", "هند", listOf("india", "mumbai", "delhi", "bangalore", "هند")),
        CountryEntry("AU", "Australia", "استرالیا", listOf("australia", "sydney", "melbourne", "استرالیا")),
        CountryEntry("BR", "Brazil", "برزیل", listOf("brazil", "sao paulo", "برزیل")),
        CountryEntry("MX", "Mexico", "مکزیک", listOf("mexico", "مکزیک")),
        CountryEntry("AR", "Argentina", "آرژانتین", listOf("argentina", "آرژانتین")),
        CountryEntry("ZA", "South Africa", "آفریقای جنوبی", listOf("south africa", "آفریقای جنوبی")),
        CountryEntry("PT", "Portugal", "پرتغال", listOf("portugal", "lisbon", "پرتغال")),
        CountryEntry("GR", "Greece", "یونان", listOf("greece", "athens", "یونان")),
        CountryEntry("CY", "Cyprus", "قبرس", listOf("cyprus", "قبرس")),
        CountryEntry("IL", "Israel", "اسرائیل", listOf("israel", "tel aviv", "اسرائیل")),
        CountryEntry("QA", "Qatar", "قطر", listOf("qatar", "doha", "قطر")),
        CountryEntry("OM", "Oman", "عمان", listOf("oman", "muscat", "عمان")),
        CountryEntry("BH", "Bahrain", "بحرین", listOf("bahrain", "بحرین")),
        CountryEntry("KW", "Kuwait", "کویت", listOf("kuwait", "کویت")),
        CountryEntry("SA", "Saudi Arabia", "عربستان", listOf("saudi arabia", "riyadh", "عربستان")),
        CountryEntry("MY", "Malaysia", "مالزی", listOf("malaysia", "kuala lumpur", "مالزی")),
        CountryEntry("TH", "Thailand", "تایلند", listOf("thailand", "bangkok", "تایلند")),
        CountryEntry("VN", "Vietnam", "ویتنام", listOf("vietnam", "ویتنام")),
        CountryEntry("ID", "Indonesia", "اندونزی", listOf("indonesia", "jakarta", "اندونزی")),
        CountryEntry("PH", "Philippines", "فیلیپین", listOf("philippines", "manila", "فیلیپین")),
        CountryEntry("KZ", "Kazakhstan", "قزاقستان", listOf("kazakhstan", "almaty", "قزاقستان")),
        CountryEntry("LU", "Luxembourg", "لوکزامبورگ", listOf("luxembourg", "لوکزامبورگ")),
        CountryEntry("IS", "Iceland", "ایسلند", listOf("iceland", "reykjavik", "ایسلند")),
        CountryEntry("MD", "Moldova", "مولداوی", listOf("moldova", "مولداوی")),
        CountryEntry("RS", "Serbia", "صربستان", listOf("serbia", "belgrade", "صربستان")),
        CountryEntry("SK", "Slovakia", "اسلواکی", listOf("slovakia", "اسلواکی")),
        CountryEntry("SI", "Slovenia", "اسلوونی", listOf("slovenia", "اسلوونی")),
        CountryEntry("HR", "Croatia", "کرواسی", listOf("croatia", "zagreb", "کرواسی")),
        CountryEntry("AL", "Albania", "آلبانی", listOf("albania", "آلبانی")),
    )

    private val byCode: Map<String, CountryEntry> = countries.associateBy { it.code }

    private val boundaryRegexCache: List<Pair<CountryEntry, Regex>> = countries.map { entry ->
        val pattern = entry.aliases
            .sortedByDescending { it.length }
            .joinToString("|") { Regex.escape(it) }
        entry to Regex("(?<![\\p{L}])($pattern)(?![\\p{L}])", RegexOption.IGNORE_CASE)
    }

    private val shortCodeTokenRegex = Regex("(?<![\\p{L}\\p{N}])([A-Z]{2})(?![\\p{L}\\p{N}])")

    private const val REGIONAL_INDICATOR_START = 0x1F1E6
    private const val REGIONAL_INDICATOR_END = 0x1F1FF

    fun resolveFromRemark(remark: String): ResolvedLocation {
        if (remark.isBlank()) return ResolvedLocation.UNKNOWN

        // 1. Flag emoji pair (highest precision)
        val flagCode = extractFlagCountryCode(remark)
        if (flagCode != null) {
            val entry = byCode[flagCode]
            if (entry != null) {
                return ResolvedLocation(
                    code = entry.code,
                    nameEn = entry.nameEn,
                    nameFa = entry.nameFa,
                    flagEmoji = isoCodeToFlagEmoji(entry.code),
                )
            }
            return ResolvedLocation(
                code = flagCode,
                nameEn = flagCode,
                nameFa = flagCode,
                flagEmoji = isoCodeToFlagEmoji(flagCode),
            )
        }

        // 2. Explicit country/city name in English or Persian
        for ((entry, regex) in boundaryRegexCache) {
            if (regex.containsMatchIn(remark)) {
                return ResolvedLocation(
                    code = entry.code,
                    nameEn = entry.nameEn,
                    nameFa = entry.nameFa,
                    flagEmoji = isoCodeToFlagEmoji(entry.code),
                )
            }
        }

        // 3. Explicit uppercase 2-letter ISO code bounded by delimiters (e.g., "DE-01", "[NL]", "| US")
        for (match in shortCodeTokenRegex.findAll(remark)) {
            val token = match.groupValues[1]
            // Avoid common non-country protocol/network tokens
            if (token in IGNORED_TWO_LETTER_TOKENS) continue
            val entry = byCode[token]
            if (entry != null) {
                return ResolvedLocation(
                    code = entry.code,
                    nameEn = entry.nameEn,
                    nameFa = entry.nameFa,
                    flagEmoji = isoCodeToFlagEmoji(entry.code),
                )
            }
        }

        return ResolvedLocation.UNKNOWN
    }

    private fun extractFlagCountryCode(text: String): String? {
        var i = 0
        while (i < text.length) {
            val first = Character.codePointAt(text, i)
            val firstCount = Character.charCount(first)
            if (first in REGIONAL_INDICATOR_START..REGIONAL_INDICATOR_END && i + firstCount < text.length) {
                val second = Character.codePointAt(text, i + firstCount)
                if (second in REGIONAL_INDICATOR_START..REGIONAL_INDICATOR_END) {
                    val c1 = ('A'.code + (first - REGIONAL_INDICATOR_START)).toChar()
                    val c2 = ('A'.code + (second - REGIONAL_INDICATOR_START)).toChar()
                    return "$c1$c2"
                }
            }
            i += firstCount
        }
        return null
    }

    fun isoCodeToFlagEmoji(isoCode: String): String {
        if (isoCode.length != 2) return ""
        val upper = isoCode.uppercase()
        val first = upper[0]
        val second = upper[1]
        if (first !in 'A'..'Z' || second !in 'A'..'Z') return ""
        val cp1 = REGIONAL_INDICATOR_START + (first - 'A')
        val cp2 = REGIONAL_INDICATOR_START + (second - 'A')
        return String(Character.toChars(cp1)) + String(Character.toChars(cp2))
    }

    private val IGNORED_TWO_LETTER_TOKENS = setOf(
        "WS", "IP", "V2", "V4", "V6", "TLS", "OK", "HD", "SS", "ID", "TCP", "UDP", "CDN", "CF",
        "GR", // avoid false match on GR? keep GR only when spelled out
        "NO", "IN", "IT", "IS", "AT", "BE", "ME", "TO", "BY", "OR", "ON", "UP", "GO", "TV", "AI",
    )
}
