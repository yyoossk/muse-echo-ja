package com.rusty.museecho.integrations

/**
 * The 47 prefectures with their capitals' coordinates, for the Setup
 * weather-location picker: the user picks a prefecture instead of typing
 * a latitude/longitude, and the weather is fetched for its capital — the
 * same arrangement as the integrated dashboard's picker. Pure data, kept
 * separate so it can be unit-tested.
 */
object Prefectures {
    data class Prefecture(val name: String, val capital: String, val lat: Double, val lon: Double)

    /** All 47, north to south (the official prefecture order). */
    val ALL: List<Prefecture> = listOf(
        Prefecture("北海道", "札幌市", 43.0621, 141.3544),
        Prefecture("青森県", "青森市", 40.8246, 140.7406),
        Prefecture("岩手県", "盛岡市", 39.7019, 141.1365),
        Prefecture("宮城県", "仙台市", 38.2682, 140.8694),
        Prefecture("秋田県", "秋田市", 39.7186, 140.1024),
        Prefecture("山形県", "山形市", 38.2554, 140.3396),
        Prefecture("福島県", "福島市", 37.7503, 140.4676),
        Prefecture("茨城県", "水戸市", 36.3418, 140.4468),
        Prefecture("栃木県", "宇都宮市", 36.5551, 139.8829),
        Prefecture("群馬県", "前橋市", 36.3895, 139.0634),
        Prefecture("埼玉県", "さいたま市", 35.8617, 139.6455),
        Prefecture("千葉県", "千葉市", 35.6073, 140.1063),
        Prefecture("東京都", "新宿区", 35.6896, 139.6917),
        Prefecture("神奈川県", "横浜市", 35.4437, 139.6380),
        Prefecture("新潟県", "新潟市", 37.9024, 139.0232),
        Prefecture("富山県", "富山市", 36.6953, 137.2113),
        Prefecture("石川県", "金沢市", 36.5947, 136.6256),
        Prefecture("福井県", "福井市", 36.0652, 136.2216),
        Prefecture("山梨県", "甲府市", 35.6642, 138.5684),
        Prefecture("長野県", "長野市", 36.6513, 138.1810),
        Prefecture("岐阜県", "岐阜市", 35.3912, 136.7223),
        Prefecture("静岡県", "静岡市", 34.9769, 138.3831),
        Prefecture("愛知県", "名古屋市", 35.1815, 136.9066),
        Prefecture("三重県", "津市", 34.7187, 136.5052),
        Prefecture("滋賀県", "大津市", 35.0045, 135.8686),
        Prefecture("京都府", "京都市", 35.0210, 135.7556),
        Prefecture("大阪府", "大阪市", 34.6937, 135.5023),
        Prefecture("兵庫県", "神戸市", 34.6901, 135.1956),
        Prefecture("奈良県", "奈良市", 34.6851, 135.8048),
        Prefecture("和歌山県", "和歌山市", 34.2260, 135.1675),
        Prefecture("鳥取県", "鳥取市", 35.5011, 134.2351),
        Prefecture("島根県", "松江市", 35.4723, 133.0505),
        Prefecture("岡山県", "岡山市", 34.6618, 133.9344),
        Prefecture("広島県", "広島市", 34.3853, 132.4553),
        Prefecture("山口県", "山口市", 34.1861, 131.4706),
        Prefecture("徳島県", "徳島市", 34.0658, 134.5593),
        Prefecture("香川県", "高松市", 34.3401, 134.0434),
        Prefecture("愛媛県", "松山市", 33.8392, 132.7657),
        Prefecture("高知県", "高知市", 33.5597, 133.5293),
        Prefecture("福岡県", "福岡市", 33.5904, 130.4017),
        Prefecture("佐賀県", "佐賀市", 33.2494, 130.2988),
        Prefecture("長崎県", "長崎市", 32.7448, 129.8737),
        Prefecture("熊本県", "熊本市", 32.7898, 130.7417),
        Prefecture("大分県", "大分市", 33.2382, 131.6126),
        Prefecture("宮崎県", "宮崎市", 31.9111, 131.4202),
        Prefecture("鹿児島県", "鹿児島市", 31.5602, 130.5581),
        Prefecture("沖縄県", "那覇市", 26.2124, 127.6809),
    )

    fun byName(name: String): Prefecture? = ALL.firstOrNull { it.name == name }

    /** The prefecture whose capital is (within ~1 km of) the given point, if any. */
    fun match(lat: Double, lon: Double): Prefecture? =
        ALL.firstOrNull { kotlin.math.abs(it.lat - lat) < 0.01 && kotlin.math.abs(it.lon - lon) < 0.01 }
}
