package com.artvenn.app.catalog

import com.artvenn.app.R
import java.text.Normalizer

// Labels are presentation only. Never send them in place of the published
// tokens. 原文 exposes individual variants, including disputed attributions.
internal object CatalogFilterLabels {
    private val province = Regex("^(.{2,})省$")
    private val bodyScript = Regex("(?:^|;)碑文([篆隶楷行草]{1,2}书)")
    private val includedScript = Regex("^[一-鿿]{1,4}刻文含([篆隶楷行草]{1,2}书)")
    private val dual = Regex("[篆隶楷行草]书、[篆隶楷行草]书")
    private val script = Regex("^([篆隶楷行草]{1,2}书)[(;]")
    private val recut = Regex("疑([一-鿿]{1,3}?)代?重刻")
    private val periods = Regex(".{1,3}及.{1,3}代")
    private val era = Regex("^([一-鿿]{1,4}?)(?:代)?(?:[(]|原书[,;])")
    private val name = Regex("^([一-鿿·]{2,8})[(]([^)]*)[)]")
    private val attribution = Regex("^(原书|馆藏归名|馆藏归属|传|传统归属|据.*传统归属)")

    fun short(field: Int, raw: String): String {
        if (field == R.string.filter_region) return province.matchEntire(raw)?.groupValues?.get(1) ?: raw
        if (field == R.string.filter_title_name) return raw
        val text = Normalizer.normalize(raw, Normalizer.Form.NFKC)
        when (field) {
            R.string.detail_fact_script_style -> {
                val main = bodyScript.find(text) ?: script.find(text) ?: includedScript.find(text)
                if (main != null) return main.groupValues[1]
                if (dual.matches(text)) return text.replace("书", "").replace("、", "·")
                return raw
            }
            R.string.detail_fact_dynasty -> {
                recut.find(text)?.let { return "疑" + it.groupValues[1] + "重刻" }
                if (periods.matches(text)) return text.dropLast(1).replace("及", "·")
                val simple = era.find(text)?.groupValues?.get(1) ?: return raw
                return when {
                    "(拟)" in text -> "拟$simple"
                    "(传统归属)" in text -> "传$simple"
                    else -> simple
                }
            }
            R.string.detail_fact_calligrapher, R.string.filter_text_author -> {
                val parsed = name.find(text)?.groupValues ?: return raw
                if (attribution.containsMatchIn(parsed[2])) return (if ("传" in parsed[2]) "传" else "") + parsed[1]
            }
        }
        return raw
    }
}
