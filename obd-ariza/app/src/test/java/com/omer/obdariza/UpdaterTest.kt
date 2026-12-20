package com.omer.obdariza

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdaterTest {
    @Test
    fun picksHighestObdRelease() {
        val json = """[{"tag_name": "obd-v1.0.4"},{"tag_name":"obd-v1.0.12"},{"tag_name":"baska-v2.0.99"},{"tag_name":"obd-v1.0.3"}]"""
        assertEquals(12, Updater.latestFrom(json))
        assertNull(Updater.latestFrom("[]"))
        assertEquals(
            "https://github.com/ofb18/ev-butce/releases/download/obd-v1.0.5/obd-ariza-1.0.5.apk",
            Updater.apkUrl(5),
        )
    }
}
