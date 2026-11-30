package com.example.hybridpdf.util

/**
 * 自然順ソート（Natural Sort Order）比較クラス
 * 例: "vol_1" -> "vol_2" -> "vol_10" のように文字列内の連続する数値を数値として比較する。
 * 全角数字（０〜９）も半角数値として正規化して比較する。
 */
object NaturalOrderComparator : Comparator<String> {

    override fun compare(a: String?, b: String?): Int {
        if (a === b) return 0
        if (a == null) return -1
        if (b == null) return 1

        val s1 = normalizeFullWidthDigits(a)
        val s2 = normalizeFullWidthDigits(b)

        var i1 = 0
        var i2 = 0
        val len1 = s1.length
        val len2 = s2.length

        while (i1 < len1 && i2 < len2) {
            val c1 = s1[i1]
            val c2 = s2[i2]

            if (c1.isDigit() && c2.isDigit()) {
                // 数値チャンクの開始・終了インデックスを取得
                val start1 = i1
                while (i1 < len1 && s1[i1].isDigit()) i1++
                val start2 = i2
                while (i2 < len2 && s2[i2].isDigit()) i2++

                // 先頭の0を除いた実質的な数値部分で比較
                var nz1 = start1
                while (nz1 < i1 && s1[nz1] == '0') nz1++
                var nz2 = start2
                while (nz2 < i2 && s2[nz2] == '0') nz2++

                val digitsLen1 = i1 - nz1
                val digitsLen2 = i2 - nz2

                // 桁数が異なる場合は桁数が多い方が大きい
                if (digitsLen1 != digitsLen2) {
                    return digitsLen1.compareTo(digitsLen2)
                }

                // 桁数が同じ場合は各桁を先頭から比較
                for (k in 0 until digitsLen1) {
                    val d1 = s1[nz1 + k]
                    val d2 = s2[nz2 + k]
                    if (d1 != d2) {
                        return d1.compareTo(d2)
                    }
                }

                // 数値として等しい場合（例: "01" vs "1"）、元の桁数が少ない方または文字数順で決定
                val rawLen1 = i1 - start1
                val rawLen2 = i2 - start2
                if (rawLen1 != rawLen2) {
                    return rawLen1.compareTo(rawLen2)
                }
            } else {
                // 大文字・小文字を区別せずに比較
                val u1 = c1.lowercaseChar()
                val u2 = c2.lowercaseChar()
                if (u1 != u2) {
                    return u1.compareTo(u2)
                }
                i1++
                i2++
            }
        }

        return (len1 - i1).compareTo(len2 - i2)
    }

    private fun normalizeFullWidthDigits(input: String): String {
        var hasFullWidth = false
        for (ch in input) {
            if (ch in '０'..'９') {
                hasFullWidth = true
                break
            }
        }
        if (!hasFullWidth) return input
        val sb = StringBuilder(input.length)
        for (ch in input) {
            if (ch in '０'..'９') {
                sb.append((ch.code - '０'.code + '0'.code).toChar())
            } else {
                sb.append(ch)
            }
        }
        return sb.toString()
    }
}
