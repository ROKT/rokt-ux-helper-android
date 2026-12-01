package com.rokt.roktux

import com.rokt.modelmapper.model.txn.SelectPageContext
import com.rokt.modelmapper.model.txn.SelectPlugin
import com.rokt.modelmapper.model.txn.SelectPluginConfig
import com.rokt.modelmapper.model.txn.SelectPluginLayout
import com.rokt.modelmapper.model.txn.SelectResponse
import com.rokt.modelmapper.model.txn.SessionToken
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RoktLayoutExperienceKeyTest {

    @Test
    fun `stableExperienceKey uses non-blank plugin instanceGuid`() {
        val response = SelectResponse(
            sessionId = "session-1",
            sessionToken = SessionToken(token = "token", expiresAt = 0L),
            pageInstanceGuid = "page-guid",
            plugins = listOf(
                SelectPlugin(
                    plugin = SelectPluginLayout(
                        config = SelectPluginConfig(instanceGuid = "plugin-guid-1"),
                    ),
                ),
            ),
        )

        assertEquals("plugin-guid-1", response.stableExperienceKey())
    }

    @Test
    fun `stableExperienceKey falls back when plugin instanceGuid is blank`() {
        val response = SelectResponse(
            sessionId = "session-1",
            sessionToken = SessionToken(token = "token", expiresAt = 0L),
            pageInstanceGuid = "page-guid",
            pageContext = SelectPageContext(pageInstanceGuid = "ctx-page-guid"),
            plugins = listOf(
                SelectPlugin(
                    plugin = SelectPluginLayout(
                        config = SelectPluginConfig(instanceGuid = "   "),
                    ),
                ),
            ),
        )

        assertEquals("session-1:ctx-page-guid", response.stableExperienceKey())
    }

    @Test
    fun `stableExperienceKey uses the top-level GUID when the page-context GUID is blank`() {
        listOf("", "   ").forEach { contextGuid ->
            val response = SelectResponse(
                sessionId = "session-1",
                sessionToken = SessionToken(token = "token", expiresAt = 0L),
                pageInstanceGuid = "page-guid",
                pageContext = SelectPageContext(pageInstanceGuid = contextGuid),
            )

            assertEquals(
                "context GUID length: ${contextGuid.length}",
                "session-1:page-guid",
                response.stableExperienceKey(),
            )
        }
    }

    @Test
    fun `stableExperienceKey never returns blank when all guids are empty`() {
        val response = SelectResponse(
            sessionId = "",
            sessionToken = SessionToken(token = "token", expiresAt = 0L),
            pageInstanceGuid = "",
            pageContext = SelectPageContext(pageInstanceGuid = ""),
            plugins = listOf(
                SelectPlugin(
                    plugin = SelectPluginLayout(
                        config = SelectPluginConfig(instanceGuid = ""),
                    ),
                ),
            ),
        )

        val key = response.stableExperienceKey()
        assertTrue(key.isNotBlank())
    }
}
