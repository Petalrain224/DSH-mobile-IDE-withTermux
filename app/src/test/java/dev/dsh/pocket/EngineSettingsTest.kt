package dev.dsh.pocket

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test fun savedPresetsRetainSeparateReasoningSelections() {
        val high = EngineSettings(model = "one", protocol = "openai-chat", reasoningEffort = "high")
        val low = EngineSettings(model = "two", reasoningEffort = "low")
        assertEquals(high, EngineSettings.from(high.json()).copy(provider = high.provider))
        assertEquals("low", EngineSettings.from(low.json()).reasoningEffort)
        assertFalse(reasoningLevels("deepseek-messages").contains("medium"))
    }
}
