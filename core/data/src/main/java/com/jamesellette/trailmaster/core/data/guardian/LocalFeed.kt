/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.guardian

import com.jamesellette.trailmaster.core.model.GuardianArea

/** Explicit allowlist of public incident views. Never discover new authorities at runtime.
 * The envelope selects providers only. Each report still needs its own intersecting polygon.
 * Check the published coded values and companion public map before adding an entry.
 */
class LocalFeed private constructor(
    val key: String, val label: String, private val codes: Codes,
    private val west: Double, private val east: Double, private val south: Double, private val north: Double,
    item: String, host: String, org: String, view: String,
) {
    val source = "https://www.arcgis.com/home/item.html?id=$item"
    val query = "https://services$host.arcgis.com/$org/arcgis/rest/services/" +
        "NoticesAndEvacuations_public_$view/FeatureServer/0/query"

    fun nearby(area: GuardianArea) = with(area.bounds) {
        east >= this@LocalFeed.west && west <= this@LocalFeed.east &&
            north >= this@LocalFeed.south && south <= this@LocalFeed.north
    }

    private enum class Codes { STANDARD, JEFFERSON, LEVY, SANTA_FE, OSWEGO, COCONINO, TETON, FRANKLIN }

    // Identical ArcGIS field names do not imply identical agency instructions.
    internal fun outsideEvacuationScope(code: String?) =
        (codes == Codes.TETON && code == "Voluntary Evacuation") ||
            (codes == Codes.FRANKLIN && (code == "Boil Advisory" || code == "Boil Order"))

    internal fun action(code: String?): Pair<String, String>? {
        if (code == "Shelter in Place") return "Shelter In Place" to "Extreme"
        return when (codes) {
            Codes.LEVY -> if (code == "Evacuation Order") "Evacuation Order" to "Extreme" else null
            Codes.OSWEGO -> if (code == "Level 3") "Evacuation Order" to "Extreme" else null
            Codes.COCONINO -> when (code) {
                "Ready" -> "Ready" to "Moderate"
                "Set" -> "Set" to "Severe"
                "Go" -> "Go" to "Extreme"
                "Voluntary Evacuation" -> "Voluntary Evacuation" to "Severe"
                "Advisory Notice", "Advisory" -> code to "Moderate"
                else -> null
            }
            // Teton uses the template's voluntary code for information only.
            Codes.TETON -> when (code) {
                "Level 1" -> "AVOID! (Avoid Area)" to "Severe"
                "Level 2" -> "Set (Prepare Now)" to "Severe"
                "Level 3" -> "GO! (Evacuation Order)" to "Extreme"
                else -> null
            }
            // Franklin County has two levels. Its separate boil-water codes are outside this check.
            Codes.FRANKLIN -> when (code) {
                "Level 1" -> "Evacuation Warning" to "Severe"
                "Level 2" -> "Mandatory Evacuation Order" to "Extreme"
                "Voluntary Evacuation" -> "Voluntary Evacuation" to "Severe"
                else -> null
            }
            Codes.STANDARD -> when (code) {
                "Level 1" -> "Advisory Notice" to "Moderate"
                "Level 2" -> "Evacuation Warning" to "Severe"
                "Level 3" -> "Mandatory Evacuation Order" to "Extreme"
                "Voluntary Evacuation" -> "Voluntary Evacuation" to "Severe"
                else -> null
            }
            Codes.JEFFERSON -> when (code) {
                "Level 1" -> "Level 1: GET READY" to "Moderate"
                "Level 2" -> "Level 2: GET SET" to "Severe"
                "Level 3" -> "Level 3: GO NOW!" to "Extreme"
                else -> null
            }
            Codes.SANTA_FE -> when (code) {
                "Level 1" -> "Level 1: Ready" to "Moderate"
                "Level 2" -> "Level 2: Set" to "Severe"
                "Level 3" -> "Level 3: Go" to "Extreme"
                else -> null
            }
        }
    }

    companion object {
        val all = listOf(
            LocalFeed("franklin-ks", "Franklin County, KS", Codes.FRANKLIN, -95.53, -95.03, 38.37, 38.76,
                "b08ba41e614447f385540032c5bfc5d8", "1", "Cdr6tOjJ99MjOR6x", "13f1d58dd67e4c04824b872eb08e7b56"),
            LocalFeed("woodland-ca", "Woodland, CA", Codes.STANDARD, -121.9, -121.64, 38.6, 38.78,
                "748644bcc252415e88fbcf30f5deef27", "5", "QfFJJU2FARaLlY26", "f9f2d69d90c047dbb654d7e86004a1c7"),
            LocalFeed("oxford-ms", "Oxford, MS", Codes.STANDARD, -89.65, -89.38, 34.22, 34.47,
                "c03bd87dcd5347518edb7cb035a4cf10", "3", "HJKXwJwr6cXL7ioD", "0f88499040cb46ca88837b8e5cb58904"),
            LocalFeed("naperville-il", "Naperville, IL", Codes.STANDARD, -88.28, -88.07, 41.63, 41.86,
                "0e5e4b6843de4a9791c1933aa989214b", "1", "rXJ6QApc2sOtl1Pd", "8d0f6a08b19848cc9dec539a9204da9d"),
            LocalFeed("fdem-fl", "Florida Division of Emergency Management", Codes.STANDARD, -87.8, -79.6, 24.4, 31.2,
                "5c225540dff44ec484f7c9fbe23f9bc3", "", "3wFbqsFPLeKqOlIK", "44fa58f6fda24081bce0176721df8ba3"),
            LocalFeed("webster-tx", "Webster, TX", Codes.STANDARD, -95.19, -95.05, 29.47, 29.59,
                "44cc84a0d7334cc5ae35e7c3a4f6b6d0", "1", "jTMGdwGfKulaQiS9", "640f0de29e3743daadd608dbe2d1c069"),
            LocalFeed("butler-ia", "Butler County, IA", Codes.STANDARD, -93.08, -92.52, 42.53, 42.93,
                "35eb233ba72740158303fe08e6ad48bc", "9", "jIUaDZdgfolKpFKx", "2552ffa94b6c45abbdc40c1ccdfa31f1"),
            LocalFeed("san-juan-nm", "San Juan County, NM", Codes.STANDARD, -109.06, -107.4, 35.98, 37.02,
                "6abc18db963a479083f241f6c3156bcb", "", "Iq7du96UAXAOM1at", "2138e33169f84386aff983b9a18b12b4"),
            LocalFeed("tarpon-springs-fl", "Tarpon Springs, FL", Codes.STANDARD, -82.86, -82.66, 28.06, 28.23,
                "64258a1527f94d148098bc70eb18be91", "7", "uPEHWbHQ6349r7Xq", "10f5ccf389fd4c2bbdd5d20db8033d31"),
            LocalFeed("virginia-beach-va", "Virginia Beach, VA", Codes.STANDARD, -76.25, -75.8, 36.53, 36.98,
                "63b5f007cf724dc7a3f2350a887fce09", "1", "iM09lHgNpufqQHem", "5f93f2a6d9584e55b5d9bbbc303e968b"),
            LocalFeed("fayetteville-nc", "Fayetteville, NC", Codes.STANDARD, -79.1, -78.7, 34.9, 35.25,
                "d6eed1e9f2aa4c5aa773e9935b70eddf", "", "j3zNT485kmwrBtMJ", "458cad8a60b540ca8ec1cbc0cd014936"),
            LocalFeed("teton-wy", "Teton County, WY", Codes.TETON, -111.1, -109.95, 43.1, 44.7,
                "3e80d18ef1a3471c8026a85cb688b9e3", "9", "6ukHJ1QHS9lvQoRO", "e8ea8c3a825645f3b74f657c09433efd"),
            LocalFeed("crawford-ia", "Crawford County, IA", Codes.STANDARD, -95.72, -95.0, 41.8, 42.26,
                "74ddd36b4def49d7ad5bff61dd658b6f", "2", "95l1Y2RBeQB2qjhe", "3384dfd429af450ebed64f4e7a0e0afb"),
            LocalFeed("homestead-fl", "Homestead, FL", Codes.STANDARD, -80.6, -80.35, 25.35, 25.57,
                "46baa775cd7b47559f7d6020dc6fb847", "3", "ITcE9rJLj52vEvej", "e8480c9cf22f43389d81178cf950ccc3"),
            LocalFeed("warren-oh", "Warren County, OH", Codes.STANDARD, -84.45, -83.95, 39.2, 39.65,
                "0611d5beaf084399835b9c735e773234", "5", "FRNJAmIEpEjJlACJ", "d5c6262607c147a98bcecc1cad472800"),
            LocalFeed("oswego-ny", "Oswego County, NY", Codes.OSWEGO, -76.75, -75.65, 43.16, 43.78,
                "fd46fe6974bb4413891d65b54aff58fd", "3", "0dC3T96jvK0z64NH", "cd898c8ef24e4c3fa379ba5a43af6184"),
            LocalFeed("oakland-mi", "Oakland County, MI", Codes.STANDARD, -83.72, -83.02, 42.42, 42.91,
                "e83f6357263443199c1605eb5877fb23", "1", "GE4Idg9FL97XBa3P", "e734ab7b131e41c5ab60388f85d2dccb"),
            LocalFeed("coconino-az", "Coconino County, AZ", Codes.COCONINO, -113.4, -110.66, 34.24, 37.02,
                "16b65691eb4c412b868d22dfcdf8531b", "1", "Rlvx5g8pKeK13apH", "a0aae2df6349455db16fc3c1b54bb422"),
            LocalFeed("jefferson-wa", "Jefferson County, WA", Codes.JEFFERSON, -124.9, -122.4, 47.45, 48.35,
                "189ca81404e9401280e5913faca2b07b", "3", "RPU019D0wA2T8GMO", "b2ad031dbe524e2b81f263cbc0e1c443"),
            LocalFeed("levy-fl", "Levy County, FL", Codes.LEVY, -83.5, -82.35, 28.95, 29.65,
                "ddc13fd3aa2a45239e2f8759a6fa1e53", "8", "L6h5cyP3ypUTPH02", "f00c7019701a48d7bae5d596c5241172"),
            LocalFeed("longmont-co", "Longmont, CO", Codes.STANDARD, -105.25, -104.95, 40.05, 40.29,
                "8b2ba986df8f4096876584a01935bc22", "1", "Sb0rgSd67ecLKIvl", "5d14f9aaa93842b19922f3a290a5bcc9"),
            LocalFeed("santa-fe-nm", "Santa Fe, NM", Codes.SANTA_FE, -106.15, -105.8, 35.48, 35.82,
                "870c196d6be94a4c816d74b8e252bfa2", "7", "p0Gk2nDbPs7KEqSZ", "f7fcd3da0f8c47eb9fd63f8c2397e9e0"),
            LocalFeed("oxnard-ca", "Oxnard, CA", Codes.STANDARD, -119.35, -119.05, 34.05, 34.32,
                "1666a14ce63e41d58f8e57dedfa7f19d", "3", "PWexKTkN39Lf339y", "74cb68f56ae342c9ac666b1d938a8109"),
            LocalFeed("ingham-mi", "Ingham County, MI", Codes.STANDARD, -84.65, -84.1, 42.4, 42.81,
                "3aa3e1b156714cc1b11522fb24f23af6", "2", "NlCDvR4wg3dBW3fG", "aa152d33b4564310a6d6848bf7190b87"),
            LocalFeed("costilla-co", "Costilla County, CO", Codes.STANDARD, -106.0, -105.05, 36.95, 37.7,
                "7f4a35c2361c4a0f81a3ad293a130b33", "7", "qznFlX1g8SfaPebZ", "7bd7f09b42464db88de63743a2063036"),
            LocalFeed("spalding-ga", "Spalding County, GA", Codes.STANDARD, -84.6, -84.0, 33.1, 33.4,
                "d5d4c5a938154040a5e6281adaae690c", "5", "IBG8fFojdkoiHAvQ", "0591fb123eb84220a93c52b5b47829e3"),
            LocalFeed("marietta-ga", "Marietta, GA", Codes.STANDARD, -84.7, -84.4, 33.82, 34.08,
                "f366e57b7dbe4b0bbb4d533356caaf86", "2", "OKqf9cl3ItPM5Rid", "aa1298dc92ea472f914127ed6b2dcee4"),
            LocalFeed("burlington-nj", "Burlington County, NJ", Codes.STANDARD, -75.1, -74.3, 39.5, 40.25,
                "ffcc16c26a2740aa8522f9310c357b6a", "1", "X3dmaNvzWUnemDAc", "2b886d419e4941aaab84061f20b9800f"),
            LocalFeed("miami-oh", "Miami County, OH", Codes.STANDARD, -84.55, -83.95, 39.88, 40.25,
                "c16a3fa1e0374be08ef25846f430bf32", "3", "wCWf4EGMg4PzHwzA", "fcfaf71f77c8484bb51953665b6f52af"),
        )
    }
}
