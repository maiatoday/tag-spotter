package net.maiatoday.tagspotter.core.a2ui

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import net.maiatoday.tagspotter.core.a2ui.engine.KmpA2UIEngine
import net.maiatoday.tagspotter.core.a2ui.engine.resolveKmpActionContext
import net.maiatoday.tagspotter.core.a2ui.engine.toNativeValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class KmpA2UIEngineTest {

    @Test
    fun testProcessProtocolMessage() {
        val engine = KmpA2UIEngine()
        val json = """
            [
              {
                "version": "v0.9",
                "createSurface": {
                  "surfaceId": "test-surf-1",
                  "catalogId": "net.maiatoday.tagspotter.hybrid"
                }
              },
              {
                "version": "v0.9",
                "updateDataModel": {
                  "surfaceId": "test-surf-1",
                  "path": "/title",
                  "value": "Hello A2UI"
                }
              },
              {
                "version": "v0.9",
                "updateComponents": {
                  "surfaceId": "test-surf-1",
                  "components": [
                    {
                      "id": "root",
                      "type": "Text",
                      "properties": {
                        "text": {"path": "/title"}
                      }
                    }
                  ]
                }
              }
            ]
        """.trimIndent()

        val surfaces = engine.processProtocolMessage(json)
        assertEquals(listOf("test-surf-1"), surfaces)

        val surface = engine.stateManager.getSurface("test-surf-1")
        assertNotNull(surface)

        val dataModel = engine.stateManager.getDataModel("test-surf-1")
        assertNotNull(dataModel)
        assertEquals("Hello A2UI", dataModel.getString("/title"))

        // Test updateDataModel
        engine.updateDataModel("test-surf-1", "/title", "Updated Title")
        assertEquals("Updated Title", dataModel.getString("/title"))

        // Test clearSurfaces
        engine.clearSurfaces()
        assertTrue(engine.stateManager.getSurface("test-surf-1") == null)
    }

    @Test
    fun testSchemaGeneration() {
        val engine = KmpA2UIEngine()
        val schema = engine.getCatalogSchemaJson()
        assertNotNull(schema)
        assertTrue(schema.isNotBlank())
        val parsed = Json.parseToJsonElement(schema).jsonObject
        val components = parsed["components"]?.jsonObject
        assertNotNull(components)
        assertTrue(components.containsKey("SpotCard"))
        assertTrue(components.containsKey("TourCard"))
        assertTrue(components.containsKey("ArtistBioCard"))
        assertTrue(components.containsKey("MapPinOverlay"))
        assertTrue(components.containsKey("Button"))
        assertTrue(components.containsKey("ChoicePicker"))
        val functions = parsed["functions"]?.jsonObject
        assertNotNull(functions)
        assertTrue(functions.containsKey("focusMap"))
        assertTrue(functions.containsKey("openSpotDetail"))
        assertTrue(functions.containsKey("openGoogleMapsRoute"))

        // Verify TourCard schema uses the renderer's actual property names
        val tourProps = components["TourCard"]?.jsonObject?.get("properties")?.jsonObject
        assertNotNull(tourProps)
        assertTrue(tourProps.containsKey("estimatedMinutes"))
        assertTrue(tourProps.containsKey("totalDistanceKm"))
        assertTrue(tourProps.containsKey("description"))

        // Verify unsupported "stretch" alignment is not advertised in Column/Row align enums
        val colAlignEnum = components["Column"]?.jsonObject?.get("properties")?.jsonObject?.get("align")?.jsonObject?.get("enum")?.jsonArray
        assertNotNull(colAlignEnum)
        assertTrue(colAlignEnum.none { it.jsonPrimitive.contentOrNull == "stretch" })
    }

    @Test
    fun testResolveKmpActionContextPreservesLiteralWaypointsArray() {
        val engine = KmpA2UIEngine()
        engine.processProtocolMessage(
            """
            [
              {"version":"v0.9","createSurface":{"surfaceId":"tour-ctx","catalogId":"net.maiatoday.tagspotter.hybrid"}},
              {"version":"v0.9","updateDataModel":{"surfaceId":"tour-ctx","path":"/tourTitle","value":"Berlin Tour"}}
            ]
            """.trimIndent()
        )
        val dataModel = engine.stateManager.getDataModel("tour-ctx")
        assertNotNull(dataModel)
        val rawContext = Json.parseToJsonElement(
            """
            {
              "tourTitle": {"path": "/tourTitle"},
              "waypoints": [
                {"title": "Stop 1", "latitude": 52.5, "longitude": 13.4},
                {"title": "Stop 2", "latitude": 52.51, "longitude": 13.41}
              ]
            }
            """.trimIndent()
        ).jsonObject

        val resolved = resolveKmpActionContext(rawContext, dataModel.createContext())
        assertNotNull(resolved)
        assertEquals("Berlin Tour", resolved["tourTitle"]?.jsonPrimitive?.contentOrNull)
        val waypoints = resolved["waypoints"]?.jsonArray
        assertNotNull(waypoints)
        assertEquals(2, waypoints.size)
        assertEquals("Stop 1", waypoints[0].jsonObject["title"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun testKmpHybridCatalogRegistersNeonOverridesAndCustomComponents() {
        val engine = KmpA2UIEngine()
        val catalog = engine.catalog
        for (name in listOf("Card", "Button", "Column", "Row", "ChoicePicker", "SpotCard", "TourCard", "ArtistBioCard", "MapPinOverlay")) {
            assertNotNull(catalog[name], "Expected catalog item '$name' to be registered")
        }
    }

    @Test
    fun testFunctionCallActionNormalizationForLocalNavigation() {
        val engine = KmpA2UIEngine()
        val payload = """
            [
              {"version":"v0.9","createSurface":{"surfaceId":"nav-1","catalogId":"net.maiatoday.tagspotter.hybrid"}},
              {"version":"v0.9","updateComponents":{"surfaceId":"nav-1","components":[
                {"id":"root","type":"Column","properties":{"children":["btn_map","btn_detail","btn_route"]}},
                {"id":"btn_map","type":"Button","properties":{"variant":"primary","child":"lbl","action":{"functionCall":{"call":"focusMap","args":{"latitude":52.5,"longitude":13.4,"title":"Berlin"}}}}},
                {"id":"btn_detail","type":"Button","properties":{"variant":"default","child":"lbl","action":{"functionCall":{"call":"openSpotDetail","args":{"spotId":"spot-42"}}}}},
                {"id":"btn_route","type":"Button","properties":{"variant":"borderless","child":"lbl","action":{"functionCall":{"call":"openGoogleMapsRoute","args":{"url":"https://maps.google.com/?q=52.5,13.4","tourTitle":"Tour"}}}}},
                {"id":"lbl","type":"Text","properties":{"text":"Go"}}
              ]}}
            ]
        """.trimIndent()
        assertEquals(listOf("nav-1"), engine.processProtocolMessage(payload))
        val surface = engine.stateManager.getSurface("nav-1")
        assertNotNull(surface)
        assertEquals(
            "view_on_map",
            surface.components["btn_map"]?.widgetData?.get("action")?.jsonObject?.get("event")?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull
        )
        assertEquals(
            "open_spot_detail",
            surface.components["btn_detail"]?.widgetData?.get("action")?.jsonObject?.get("event")?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull
        )
        assertEquals(
            "open_tour_in_google_maps",
            surface.components["btn_route"]?.widgetData?.get("action")?.jsonObject?.get("event")?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull
        )
    }

    @Test
    fun testAllSixFixtureTypesHydrateAndNormalize() {
        val engine = KmpA2UIEngine()

        // 1. SpotCard with isSaved binding
        val spotJson = """
            [
              {"version":"v0.9","createSurface":{"surfaceId":"spot-1","catalogId":"net.maiatoday.tagspotter.hybrid"}},
              {"version":"v0.9","updateDataModel":{"surfaceId":"spot-1","path":"/spot","value":{"title":"Cosmic Chameleon","artist":"AeroFlux","isStarred":false,"isSaved":false}}},
              {"version":"v0.9","updateComponents":{"surfaceId":"spot-1","components":[
                {"id":"root","type":"SpotCard","properties":{"spotId":"spot-01","title":{"path":"/spot/title"},"artist":{"path":"/spot/artist"},"tags":["stencil","mural"],"latitude":52.49,"longitude":13.24,"isStarred":{"path":"/spot/isStarred"},"isSaved":{"path":"/spot/isSaved"}}}
              ]}}
            ]
        """.trimIndent()
        assertEquals(listOf("spot-1"), engine.processProtocolMessage(spotJson))
        assertNotNull(engine.stateManager.getSurface("spot-1"))
        val spotData = engine.stateManager.getDataModel("spot-1")
        assertNotNull(spotData)
        assertEquals(false, spotData.getBoolean("/spot/isSaved"))
        engine.updateDataModel("spot-1", "/spot/isSaved", true)
        assertEquals(true, spotData.getBoolean("/spot/isSaved"))

        // 2. TourCard
        val tourJson = """
            [
              {"version":"v0.9","createSurface":{"surfaceId":"tour-1","catalogId":"net.maiatoday.tagspotter.hybrid"}},
              {"version":"v0.9","updateDataModel":{"surfaceId":"tour-1","path":"/tour","value":{"title":"Mitte Tour","description":"4 murals","estimatedMinutes":45,"totalDistanceKm":2.1}}},
              {"version":"v0.9","updateComponents":{"surfaceId":"tour-1","components":[
                {"id":"root","type":"TourCard","properties":{"tourTitle":{"path":"/tour/title"},"description":{"path":"/tour/description"},"estimatedMinutes":{"path":"/tour/estimatedMinutes"},"totalDistanceKm":{"path":"/tour/totalDistanceKm"},"waypoints":[{"index":1,"title":"Stop 1","latitude":52.52,"longitude":13.40,"completed":false}]}}
              ]}}
            ]
        """.trimIndent()
        assertEquals(listOf("tour-1"), engine.processProtocolMessage(tourJson))
        assertNotNull(engine.stateManager.getSurface("tour-1"))

        // 3. ArtistBioCard
        val artistJson = """
            [
              {"version":"v0.9","createSurface":{"surfaceId":"artist-1","catalogId":"net.maiatoday.tagspotter.hybrid"}},
              {"version":"v0.9","updateDataModel":{"surfaceId":"artist-1","path":"/artist","value":{"artistName":"Kira Volt","bio":"UV stencils"}}},
              {"version":"v0.9","updateComponents":{"surfaceId":"artist-1","components":[
                {"id":"root","type":"ArtistBioCard","properties":{"artistName":{"path":"/artist/artistName"},"bio":{"path":"/artist/bio"},"styles":["Stencil","Mural"],"artworks":[{"id":"a1","title":"Aurora","imageUrl":"https://example.com/a1.jpg"}]}}
              ]}}
            ]
        """.trimIndent()
        assertEquals(listOf("artist-1"), engine.processProtocolMessage(artistJson))
        assertNotNull(engine.stateManager.getSurface("artist-1"))

        // 4. Quiz (Basic Catalog + canonical event action + ChoicePicker + Text variant)
        val quizJson = """
            [
              {"version":"v0.9","createSurface":{"surfaceId":"quiz-1","catalogId":"net.maiatoday.tagspotter.hybrid"}},
              {"version":"v0.9","updateComponents":{"surfaceId":"quiz-1","components":[
                {"id":"root","type":"Card","properties":{"child":"col1"}},
                {"id":"col1","type":"Column","properties":{"children":["q_title","picker","submit_btn"]}},
                {"id":"q_title","type":"Text","properties":{"text":"Style Quiz","variant":"H3"}},
                {"id":"picker","type":"ChoicePicker","properties":{"options":[{"id":"opt-1","label":"Wheatpaste"},{"id":"opt-2","label":"Stencil"}],"value":{"path":"/selectedOption"}}},
                {"id":"submit_btn","type":"Button","properties":{"child":"btn_label","action":{"event":{"name":"answer_quiz","context":{"quizId":"q1","selectedOption":{"path":"/selectedOption"}}}}}},
                {"id":"btn_label","type":"Text","properties":{"text":"Submit"}}
              ]}}
            ]
        """.trimIndent()
        assertEquals(listOf("quiz-1"), engine.processProtocolMessage(quizJson))
        val quizSurface = engine.stateManager.getSurface("quiz-1")
        assertNotNull(quizSurface)
        assertEquals("h3", quizSurface.components["q_title"]?.widgetData?.get("variant")?.jsonPrimitive?.contentOrNull)
        val normalizedOptions = quizSurface.components["picker"]?.widgetData?.get("options")?.jsonArray
        assertNotNull(normalizedOptions)
        assertEquals("opt-1", normalizedOptions[0].jsonObject["value"]?.jsonPrimitive?.contentOrNull)

        // 5. Legacy clientEvent & variant casing normalization
        val legacyEventJson = """
            [
              {"version":"v0.9","createSurface":{"surfaceId":"legacy-1","catalogId":"net.maiatoday.tagspotter.hybrid"}},
              {"version":"v0.9","updateComponents":{"surfaceId":"legacy-1","components":[
                {"id":"root","type":"Card","properties":{"child":"col1"}},
                {"id":"col1","type":"Column","properties":{"children":["l_title","l_btn"]}},
                {"id":"l_title","type":"Text","properties":{"text":"Submit Feedback","variant":"Body"}},
                {"id":"l_btn","type":"Button","properties":{"child":"l_label","action":{"functionCall":{"call":"clientEvent","args":{"name":"answer_quiz","quizId":"q1","selectedOption":{"path":"/selectedOption"}}}}}},
                {"id":"l_label","type":"Text","properties":{"text":"Submit"}}
              ]}}
            ]
        """.trimIndent()
        assertEquals(listOf("legacy-1"), engine.processProtocolMessage(legacyEventJson))
        val legacySurface = engine.stateManager.getSurface("legacy-1")
        assertNotNull(legacySurface)
        assertEquals("body", legacySurface.components["l_title"]?.widgetData?.get("variant")?.jsonPrimitive?.contentOrNull)
        val legacyAction = legacySurface.components["l_btn"]?.widgetData?.get("action")?.jsonObject
        assertEquals("answer_quiz", legacyAction?.get("event")?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull)

        // 6. MapPinOverlay + MapPinOverlayWidget alias normalization
        val mapAliasJson = """
            [
              {"version":"v0.9","createSurface":{"surfaceId":"map-1","catalogId":"net.maiatoday.tagspotter.hybrid"}},
              {"version":"v0.9","updateComponents":{"surfaceId":"map-1","components":[
                {"id":"root","type":"MapPinOverlayWidget","properties":{"title":"Kreuzberg Cluster","centerLatitude":52.499,"centerLongitude":13.418,"zoomLevel":15.0,"pins":[{"id":"p1","title":"Astronaut","latitude":52.5015,"longitude":13.419,"category":"Mural"}]}}
              ]}}
            ]
        """.trimIndent()
        assertEquals(listOf("map-1"), engine.processProtocolMessage(mapAliasJson))
        val mapSurface = engine.stateManager.getSurface("map-1")
        assertNotNull(mapSurface)
        assertEquals("MapPinOverlay", mapSurface.components["root"]?.widgetType)
    }

    @Test
    fun testJsonElementToNativeValuePreservesListsAndNumbers() {
        val ctx = buildJsonObject {
            put("spotId", "spot-1")
            put("latitude", 52.4972)
            put("isSaved", true)
            put("tags", JsonArray(listOf(JsonPrimitive("stencil"), JsonPrimitive("mural"))))
        }
        val nativeMap = ctx.toNativeValue() as Map<*, *>
        assertEquals("spot-1", nativeMap["spotId"])
        assertEquals(52.4972, nativeMap["latitude"])
        assertEquals(true, nativeMap["isSaved"])
        assertEquals(listOf("stencil", "mural"), nativeMap["tags"])
    }

    @Test
    fun testNavigationFunctionCallsNormalizeToEventsForKmpEngine() {
        val engine = KmpA2UIEngine()
        val payload = """
            [
              {"version":"v0.9","createSurface":{"surfaceId":"nav-1","catalogId":"net.maiatoday.tagspotter.hybrid"}},
              {"version":"v0.9","updateComponents":{"surfaceId":"nav-1","components":[
                {"id":"root","type":"Column","properties":{"children":["detail_btn","map_btn"]}},
                {"id":"detail_btn","type":"Button","properties":{"child":"d_lbl","action":{"functionCall":{"call":"openSpotDetail","args":{"spotId":"spot-uuid-42"}}}}},
                {"id":"d_lbl","type":"Text","properties":{"text":"Open Detail"}},
                {"id":"map_btn","type":"Button","properties":{"child":"m_lbl","action":{"functionCall":{"call":"focusMap","args":{"latitude":52.52,"longitude":13.40,"title":"Mural"}}}}},
                {"id":"m_lbl","type":"Text","properties":{"text":"Focus Map"}}
              ]}}
            ]
        """.trimIndent()

        assertEquals(listOf("nav-1"), engine.processProtocolMessage(payload))
        val surface = engine.stateManager.getSurface("nav-1")
        assertNotNull(surface)

        val detailAction = surface.components["detail_btn"]?.widgetData?.get("action")?.jsonObject
        val detailEvent = detailAction?.get("event")?.jsonObject
        assertEquals("open_spot_detail", detailEvent?.get("name")?.jsonPrimitive?.contentOrNull)
        assertEquals("spot-uuid-42", detailEvent?.get("context")?.jsonObject?.get("spotId")?.jsonPrimitive?.contentOrNull)

        val mapAction = surface.components["map_btn"]?.widgetData?.get("action")?.jsonObject
        val mapEvent = mapAction?.get("event")?.jsonObject
        assertEquals("view_on_map", mapEvent?.get("name")?.jsonPrimitive?.contentOrNull)
        assertEquals("Mural", mapEvent?.get("context")?.jsonObject?.get("title")?.jsonPrimitive?.contentOrNull)
    }
}
