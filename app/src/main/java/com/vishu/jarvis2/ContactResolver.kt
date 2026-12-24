package com.vishu.jarvis2

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract

/**
 * Finds a contact from a spoken name. Handles Hindi (Devanagari) and Hinglish,
 * spelling differences (Rahul / Rahool), partial names and small recognition errors.
 *
 * Needs READ_CONTACTS permission (request it at runtime too, not only in the manifest).
 */
object ContactResolver {

    data class Contact(val name: String, val number: String, val score: Double)

    fun hasPermission(ctx: Context): Boolean =
        ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /** Best match for the spoken name, or null if nothing is close enough. */
    fun find(ctx: Context, spoken: String): Contact? = findAll(ctx, spoken).firstOrNull()

    fun findAll(ctx: Context, spoken: String, min: Double = 0.6): List<Contact> {
        if (!hasPermission(ctx)) return emptyList()
        val q = normalize(spoken, isQuery = true)
        if (q.isEmpty()) return emptyList()

        val out = ArrayList<Contact>()
        val cur = ctx.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            ),
            null, null, null
        ) ?: return emptyList()

        cur.use {
            while (it.moveToNext()) {
                val name = it.getString(0) ?: continue
                val num = it.getString(1) ?: continue
                val s = score(q, normalize(name, isQuery = false))
                if (s >= min) out.add(Contact(name, num, s))
            }
        }
        return out
            .sortedByDescending { it.score }
            .distinctBy { c -> c.number.filter { ch -> ch.isDigit() }.takeLast(10) }
    }

    /** How similar two names are (0..1). Used to find apps by spoken name. */
    fun similarity(a: String, b: String): Double {
        val x = normalize(a, isQuery = false)
        val y = normalize(b, isQuery = false)
        return if (x.isEmpty() || y.isEmpty()) 0.0 else score(x, y)
    }

    // ---------- matching ----------

    private val fillers = setOf(
        "call", "kol", "phone", "dial", "ko", "karo", "kar", "do", "number",
        "contact", "message", "msg", "bhejo", "please"
    )

    private fun normalize(s: String, isQuery: Boolean): String {
        var x = translit(s.lowercase())
        x = x.replace(Regex("[^a-z0-9 ]"), " ")
        x = x.replace("aa", "a").replace("ee", "i").replace("oo", "u")
            .replace("w", "v").replace("z", "j").replace("ph", "f")
        x = x.replace(Regex("(.)\\1+"), "\$1")
        val parts = x.split(' ').filter { it.isNotEmpty() }
        val cleaned = if (isQuery) parts.filter { it !in fillers } else parts
        return cleaned.joinToString(" ")
    }

    private fun score(q: String, n: String): Double {
        if (q == n) return 1.0
        val qt = q.split(' ').filter { it.isNotEmpty() }
        val nt = n.split(' ').filter { it.isNotEmpty() }
        if (qt.isEmpty() || nt.isEmpty()) return 0.0

        val tokenAvg = qt.map { t ->
            nt.maxOf { w ->
                if (t.length >= 3 && w.startsWith(t)) maxOf(0.85, sim(t, w)) else sim(t, w)
            }
        }.average()

        val whole = sim(q.replace(" ", ""), n.replace(" ", ""))
        val shorter = minOf(q.length, n.length)
        val contains = if (shorter >= 3 && (n.contains(q) || q.contains(n))) 0.9 else 0.0
        return maxOf(whole, tokenAvg * 0.95, contains)
    }

    private fun sim(a: String, b: String): Double {
        val m = maxOf(a.length, b.length)
        return if (m == 0) 1.0 else 1.0 - lev(a, b).toDouble() / m
    }

    private fun lev(a: String, b: String): Int {
        if (a == b) return 0
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..b.length) {
                val tmp = dp[j]
                dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = tmp
            }
        }
        return dp[b.length]
    }

    // ---------- Devanagari -> Latin ----------

    private val cons = mapOf(
        'क' to "k", 'ख' to "kh", 'ग' to "g", 'घ' to "gh", 'ङ' to "n",
        'च' to "ch", 'छ' to "chh", 'ज' to "j", 'झ' to "jh", 'ञ' to "n",
        'ट' to "t", 'ठ' to "th", 'ड' to "d", 'ढ' to "dh", 'ण' to "n",
        'त' to "t", 'थ' to "th", 'द' to "d", 'ध' to "dh", 'न' to "n",
        'प' to "p", 'फ' to "f", 'ब' to "b", 'भ' to "bh", 'म' to "m",
        'य' to "y", 'र' to "r", 'ल' to "l", 'व' to "v", 'श' to "sh",
        'ष' to "sh", 'स' to "s", 'ह' to "h",
        '\u0958' to "q", '\u0959' to "kh", '\u095A' to "g", '\u095B' to "j",
        '\u095C' to "r", '\u095D' to "rh", '\u095E' to "f", '\u095F' to "y"
    )

    private val vowels = mapOf(
        'अ' to "a", 'आ' to "aa", 'इ' to "i", 'ई' to "ee", 'उ' to "u", 'ऊ' to "oo",
        'ऋ' to "ri", 'ए' to "e", 'ऐ' to "ai", 'ओ' to "o", 'औ' to "au", 'ऑ' to "o"
    )

    private val matra = mapOf(
        'ा' to "aa", 'ि' to "i", 'ी' to "ee", 'ु' to "u", 'ू' to "oo", 'ृ' to "ri",
        'े' to "e", 'ै' to "ai", 'ो' to "o", 'ौ' to "au", 'ॉ' to "o", 'ॅ' to "e"
    )

    private fun translit(s: String): String {
        if (s.none { it in '\u0900'..'\u097F' }) return s
        val sb = StringBuilder()
        var inherent = false

        fun dropInherent() {
            if (inherent && sb.isNotEmpty()) sb.setLength(sb.length - 1)
            inherent = false
        }

        for (ch in s) {
            when {
                cons.containsKey(ch) -> { sb.append(cons[ch]).append('a'); inherent = true }
                matra.containsKey(ch) -> { dropInherent(); sb.append(matra[ch]) }
                vowels.containsKey(ch) -> { inherent = false; sb.append(vowels[ch]) }
                ch == '\u094D' -> dropInherent()                       // halant
                ch == '\u093C' -> { }                                  // nukta
                ch == '\u0902' || ch == '\u0901' -> { inherent = false; sb.append('n') }
                ch == '\u0903' -> { inherent = false; sb.append('h') }
                else -> { dropInherent(); sb.append(ch) }              // space, Latin, digits
            }
        }
        dropInherent()
        return sb.toString()
    }
}
