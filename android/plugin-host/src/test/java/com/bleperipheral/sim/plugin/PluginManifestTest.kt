package com.bleperipheral.sim.plugin

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginManifestTest {

    @Test
    fun `parses web plugin manifest without dex fields`() {
        val manifest = PluginManifest.parse(JSONObject(MANIFEST_JSON))

        assertEquals("com.bleperipheral.example.web", manifest.id)
        assertEquals("1.0.0", manifest.version)
        assertEquals(1, manifest.runtime.apiVersion)
        assertEquals("0.1.0", manifest.runtime.pluginCoreVersion)
        assertEquals("index.html", manifest.runtime.entry)
        assertEquals("plugin-icon.webp", manifest.icon)
        assertEquals("80", manifest.configFields.single().defaultValue)
        assertFalse(MANIFEST_JSON.contains("plugin.dex"))
        assertFalse(MANIFEST_JSON.contains("entryClass"))
    }

    @Test
    fun `serializes runtime metadata for the web UI`() {
        val json = PluginManifest.parse(JSONObject(MANIFEST_JSON)).toJson()
        val runtime = json.getJSONObject("runtime")

        assertEquals("web", runtime.getString("format"))
        assertEquals(1, runtime.getInt("apiVersion"))
        assertEquals("0.1.0", runtime.getString("pluginCoreVersion"))
        assertEquals("index.html", runtime.getString("entry"))
        assertEquals("plugin-icon.webp", json.getString("icon"))
        assertTrue(!runtime.has("entryClass"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects dex manifests`() {
        PluginManifest.parse(JSONObject(MANIFEST_JSON.replace("\"web\"", "\"dex\"")))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects unsafe plugin icon paths`() {
        PluginManifest.parse(JSONObject(MANIFEST_JSON.replace("plugin-icon.webp", "../icon.webp")))
    }

    private companion object {
        const val MANIFEST_JSON = """
        {
          "schemaVersion": 1,
          "id": "com.bleperipheral.example.web",
          "name": "Web Example",
          "version": "1.0.0",
          "description": "test",
          "icon": "plugin-icon.webp",
          "runtime": {
            "format": "web",
            "apiVersion": 1,
            "pluginCoreVersion": "0.1.0",
            "entry": "index.html"
          },
          "configFields": [
            {
              "key": "defaultBattery",
              "type": "integer",
              "label": "Battery",
              "default": "80"
            }
          ]
        }
        """
    }
}
