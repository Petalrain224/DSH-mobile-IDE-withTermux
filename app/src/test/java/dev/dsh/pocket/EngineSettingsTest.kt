package dev.dsh.pocket

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineSettingsTest {
    @Test fun oldPresetsKeepProviderDefaults() {
        val settings = EngineSettings.from(JSONObject().put("model", "existing"))
        assertEquals("", settings.reasoningEffort)
        assertEquals("existing", settings.model)
    }

    @Test fun contextWindowModeSurvivesOldJsonAndManualRoundTrip() {
        val old = EngineSettings.from(JSONObject().put("model", "existing"))
        assertEquals("auto", old.contextWindowMode)
        val custom = EngineSettings(protocol = "openai-chat", baseUrl = "https://example.test/v1",
            contextWindow = 200000, contextWindowMode = "manual")
        assertEquals(200000, custom.effectiveContextWindow)
        assertEquals("manual", EngineSettings.from(custom.json()).contextWindowMode)
        assertEquals(131072, EngineSettings(protocol = "openai-chat", baseUrl = "https://example.test/v1",
            contextWindowMode = "auto").effectiveContextWindow)
    }

    @Test fun autoModeKeepsStoredManualValueAndResolvesDeepSeekToOneMillion() {
        val official = EngineSettings(provider = "deepseek-official", protocol = "deepseek-messages",
            baseUrl = "https://api.deepseek.com/anthropic", contextWindow = 777777,
            contextWindowMode = "auto")
        assertEquals(1_000_000, official.effectiveContextWindow)
        val roundTrip = EngineSettings.from(official.json())
        assertEquals("auto", roundTrip.contextWindowMode)
        assertEquals(777777, roundTrip.contextWindow)
        assertEquals(777777, roundTrip.copy(contextWindowMode = "manual").effectiveContextWindow)
        val custom = EngineSettings(protocol = "openai-chat", baseUrl = "https://example.test/v1",
            contextWindow = 777777, contextWindowMode = "auto")
        assertEquals(131072, custom.effectiveContextWindow)
        assertTrue(custom.contextWindowNeedsManual)
        assertFalse(EngineSettings(protocol = "openai-chat", baseUrl = "https://example.test/v1",
            contextWindowMode = "manual").contextWindowNeedsManual)
    }

    @Test fun savedPresetsRetainSeparateReasoningSelections() {
        val high = EngineSettings(model = "one", protocol = "openai-chat", reasoningEffort = "high")
        val low = EngineSettings(model = "two", reasoningEffort = "low")
        assertEquals(high, EngineSettings.from(high.json()).copy(provider = high.provider))
        assertEquals("low", EngineSettings.from(low.json()).reasoningEffort)
        assertFalse(reasoningLevels("deepseek-messages").contains("medium"))
    }
}
