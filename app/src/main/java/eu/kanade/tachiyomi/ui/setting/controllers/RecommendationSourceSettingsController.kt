package eu.kanade.tachiyomi.ui.setting.controllers

import androidx.preference.PreferenceScreen
import eu.kanade.tachiyomi.data.recommendation.RecommendationSourcePolicyStore
import eu.kanade.tachiyomi.source.SourceManager
import eu.kanade.tachiyomi.ui.setting.SettingsLegacyController
import eu.kanade.tachiyomi.ui.setting.defaultValue
import eu.kanade.tachiyomi.ui.setting.editTextPreference
import eu.kanade.tachiyomi.ui.setting.intListPreference
import eu.kanade.tachiyomi.ui.setting.onChange
import eu.kanade.tachiyomi.ui.setting.preferenceCategory
import eu.kanade.tachiyomi.ui.setting.switchPreference
import java.util.Locale
import uy.kohesive.injekt.injectLazy
import yokai.i18n.MR
import yokai.util.lang.getString
import eu.kanade.tachiyomi.ui.setting.titleMRes as titleRes

class RecommendationSourceSettingsController : SettingsLegacyController() {
    private val sourceManager: SourceManager by injectLazy()

    override fun setupPreferenceScreen(screen: PreferenceScreen) = screen.apply {
        titleRes = MR.strings.recommendation_source_settings
        val policyStore = RecommendationSourcePolicyStore(preferences)

        preferenceCategory {
            titleRes = MR.strings.general
            editTextPreference(activity) {
                key = "recommendation_keyword_filter_v1"
                titleRes = MR.strings.recommendation_keyword_filter
                dialogSummary = context.getString(MR.strings.recommendation_keyword_filter_summary)
                defaultValue = ""
            }
        }

        sourceManager.getOnlineSources()
            .sortedWith(compareBy({ it.lang }, { it.name.lowercase(Locale.ROOT) }))
            .groupBy { it.lang }
            .forEach { (language, sources) ->
                preferenceCategory {
                    title = language.uppercase(Locale.ROOT)
                    sources.forEach { source ->
                        switchPreference {
                            key = "recommendation_source_${source.id}_enabled_v1"
                            title = source.name
                            summary = context.getString(MR.strings.recommendation_source_enabled_summary)
                            defaultValue = true
                            onChange {
                                policyStore.setEnabled(source.id, it as Boolean)
                                true
                            }
                        }
                        intListPreference(activity) {
                            key = "recommendation_source_${source.id}_interval_v1"
                            title = context.getString(MR.strings.recommendation_request_rate, source.name)
                            entries = listOf(
                                context.getString(MR.strings.recommendation_rate_unlimited),
                                context.getString(MR.strings.recommendation_rate_4_second),
                                context.getString(MR.strings.recommendation_rate_2_second),
                                context.getString(MR.strings.recommendation_rate_1_second),
                                context.getString(MR.strings.recommendation_rate_1_2_seconds),
                                context.getString(MR.strings.recommendation_rate_1_5_seconds),
                                context.getString(MR.strings.recommendation_rate_1_10_seconds),
                            )
                            entryValues = listOf(0, 250, 500, 1_000, 2_000, 5_000, 10_000)
                            defaultValue = 0
                            onChange {
                                policyStore.setInterval(source.id, (it as Int).toLong())
                                true
                            }
                        }
                    }
                }
            }
    }
}
