package dev.dsh.pocket

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeepSeekBalanceTest {
    private fun settings(provider: String = "deepseek-official", baseUrl: String = "",
                         protocol: String = "openai-chat", apiKey: String = "secret") =
        EngineSettings(provider = provider, baseUrl = baseUrl, protocol = protocol, apiKey = apiKey)

    @Test
    fun theDefaultDeepSeekPresetIsOfficialEvenWithAnEmptyAddress() {
        assertTrue(isDeepSeekOfficialEndpoint(settings()))
        assertTrue(isDeepSeekOfficialEndpoint(settings(provider = "deepseek-official", protocol = "openai-chat")))
        assertTrue(isDeepSeekOfficialEndpoint(settings(provider = "pocket-openai", protocol = "deepseek-messages")))
    }

    @Test
    fun customGatewaysAreNotQueriedWithTheirKey() {
        assertFalse(isDeepSeekOfficialEndpoint(settings(provider = "pocket-openai")))
        assertFalse(isDeepSeekOfficialEndpoint(settings(provider = "pocket-openai", baseUrl = "https://proxy.example/v1")))
        assertFalse(isDeepSeekOfficialEndpoint(settings(provider = "pocket-openai", baseUrl = "https://api.deepseek.com.evil.example/v1")))
        assertFalse(canQueryBalance(settings(provider = "pocket-openai", baseUrl = "https://proxy.example/v1")))
    }

    @Test
    fun theOfficialHostAndKeyAreRequiredForBalanceQueries() {
        assertTrue(canQueryBalance(settings(baseUrl = "https://api.deepseek.com/anthropic")))
        assertTrue(canQueryBalance(settings(baseUrl = "http://api.deepseek.com")))
        assertFalse(canQueryBalance(settings(apiKey = "")))
        assertFalse(canQueryBalance(settings(provider = "pocket-openai", baseUrl = "https://proxy.example/v1")))
    }

    @Test
    fun balanceJsonKeepsEveryCurrencyAndItsBreakdown() {
        val body = """
            {
              "is_available": true,
              "balance_infos": [
                {"currency": "CNY", "total_balance": "12.34", "granted_balance": "2.00", "topped_up_balance": "10.34"},
                {"currency": "USD", "total_balance": "1.50", "granted_balance": "0.00", "topped_up_balance": "1.50"}
              ]
            }
        """.trimIndent()
        val parsed = parseDeepSeekBalance(body, checkedAt = 1234L)
        assertTrue(parsed.available)
        assertEquals(1234L, parsed.checkedAt)
        assertEquals(2, parsed.items.size)
        assertEquals("CNY", parsed.items[0].currency)
        assertEquals("12.34", parsed.items[0].total)
        assertEquals("2.00", parsed.items[0].granted)
        assertEquals("10.34", parsed.items[0].toppedUp)
        assertEquals("USD", parsed.items[1].currency)
    }

    @Test
    fun anUnavailableAccountWithoutBreakdownIsStillParsed() {
        val parsed = parseDeepSeekBalance("""{"is_available":false}""")
        assertFalse(parsed.available)
        assertTrue(parsed.items.isEmpty())
    }
}
