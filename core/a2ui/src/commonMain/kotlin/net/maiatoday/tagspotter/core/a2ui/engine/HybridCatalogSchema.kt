package net.maiatoday.tagspotter.core.a2ui.engine

/**
 * Shared Draft 2020-12 JSON Schema for the TagSpotter Hybrid A2UI catalog.
 *
 * Used by [KmpA2UIEngine.getCatalogSchemaJson] so Desktop (JVM) and other KMP targets
 * pass the same custom component property schemas and local function definitions to the LLM
 * as Android's `getJetpackHybridCatalogSchemaJson()`.
 */
internal val HYBRID_CATALOG_SCHEMA_JSON: String = """
{
  "${"$"}schema": "https://json-schema.org/draft/2020-12/schema",
  "catalogId": "net.maiatoday.tagspotter.hybrid",
  "type": "object",
  "components": {
    "Card": {
      "type": "object",
      "description": "Neon-styled container card wrapping a single child component",
      "properties": {
        "child": { "type": "string", "description": "Child component ID" }
      },
      "required": ["child"]
    },
    "Column": {
      "type": "object",
      "description": "Vertical layout container with 8dp default spacing",
      "properties": {
        "children": { "type": "array", "items": { "type": "string" } },
        "justify": { "type": "string", "enum": ["start", "center", "end", "spaceBetween", "spaceAround", "spaceEvenly"] },
        "align": { "type": "string", "enum": ["start", "center", "end"] }
      },
      "required": ["children"]
    },
    "Row": {
      "type": "object",
      "description": "Horizontal layout container with 8dp default spacing",
      "properties": {
        "children": { "type": "array", "items": { "type": "string" } },
        "justify": { "type": "string", "enum": ["start", "center", "end", "spaceBetween", "spaceAround", "spaceEvenly"] },
        "align": { "type": "string", "enum": ["start", "center", "end"] }
      },
      "required": ["children"]
    },
    "Text": {
      "type": "object",
      "properties": {
        "text": { "type": "string" },
        "variant": { "type": "string", "enum": ["h1", "h2", "h3", "h4", "h5", "body", "caption"] }
      },
      "required": ["text"]
    },
    "Button": {
      "type": "object",
      "description": "Neon-styled interactive button",
      "properties": {
        "child": { "type": "string", "description": "Child component ID (usually Text)" },
        "variant": { "type": "string", "enum": ["primary", "default", "borderless"], "default": "default" },
        "action": { "type": "object", "description": "Either {\"event\":{\"name\",\"context\"}} or {\"functionCall\":{\"call\",\"args\"}}" }
      },
      "required": ["child", "action"]
    },
    "ChoicePicker": {
      "type": "object",
      "description": "Single-select or multi-select option picker",
      "properties": {
        "label": { "type": "string" },
        "variant": { "type": "string", "enum": ["mutuallyExclusive", "multipleSelection"], "default": "mutuallyExclusive" },
        "displayStyle": { "type": "string", "enum": ["checkbox", "chips"], "default": "checkbox" },
        "options": {
          "type": "array",
          "items": {
            "type": "object",
            "properties": {
              "value": { "type": "string" },
              "label": { "type": "string" }
            },
            "required": ["value", "label"]
          }
        },
        "value": { "description": "Data model path binding or selected values" }
      },
      "required": ["options", "value"]
    },
    "TextField": {
      "type": "object",
      "properties": {
        "label": { "type": "string" },
        "value": { "description": "Data model path binding" }
      }
    },
    "CheckBox": {
      "type": "object",
      "properties": {
        "label": { "type": "string" },
        "value": { "description": "Boolean data model path binding" }
      }
    },
    "Divider": { "type": "object", "properties": {} },
    "Image": {
      "type": "object",
      "properties": {
        "url": { "type": "string" },
        "alt": { "type": "string" }
      },
      "required": ["url"]
    },
    "SpotCard": {
      "type": "object",
      "description": "Neon cyberpunk street art spot card",
      "properties": {
        "spotId": { "type": "string", "description": "Unique ID of the spot" },
        "title": { "type": "string", "description": "Title of the spot" },
        "artist": { "type": "string", "description": "Artist name" },
        "category": { "type": "string", "description": "Spot category (e.g. graffiti, sculpture)" },
        "imageUrl": { "type": "string", "description": "Spot photo URL" },
        "tags": { "type": "array", "items": { "type": "string" }, "description": "List of tags" },
        "distanceMeters": { "type": "number", "description": "Distance in meters" },
        "latitude": { "type": "number", "description": "Latitude" },
        "longitude": { "type": "number", "description": "Longitude" },
        "isStarred": { "type": "boolean", "description": "Whether the spot is starred" },
        "isSaved": { "type": "boolean", "description": "Whether the spot is saved to the user's catalog" }
      },
      "required": ["title"]
    },
    "TourCard": {
      "type": "object",
      "description": "Neon cyberpunk walking tour itinerary card",
      "properties": {
        "tourId": { "type": "string", "description": "Unique ID of the tour" },
        "title": { "type": "string", "description": "Tour title" },
        "tourTitle": { "type": "string", "description": "Alternative tour title" },
        "description": { "type": "string", "description": "Tour description or neighborhood overview" },
        "estimatedMinutes": { "type": "number", "description": "Estimated duration in minutes" },
        "totalDistanceKm": { "type": "number", "description": "Total distance in kilometers" },
        "googleMapsUrl": { "type": "string", "description": "Google Maps walking directions URL" },
        "waypoints": {
          "type": "array",
          "description": "Ordered list of tour stops",
          "items": {
            "type": "object",
            "properties": {
              "title": { "type": "string" },
              "description": { "type": "string" },
              "latitude": { "type": "number" },
              "longitude": { "type": "number" }
            },
            "required": ["title", "latitude", "longitude"]
          }
        }
      },
      "required": ["title"]
    },
    "ArtistBioCard": {
      "type": "object",
      "description": "Neon cyberpunk street artist biography card",
      "properties": {
        "artistName": { "type": "string", "description": "Artist name" },
        "bio": { "type": "string", "description": "Artist biography" },
        "avatarUrl": { "type": "string", "description": "Verified avatar image URL" },
        "activeYears": { "type": "string", "description": "Active years range" },
        "styles": { "type": "array", "items": { "type": "string" }, "description": "Known styles" },
        "artworks": {
          "type": "array",
          "description": "Cataloged artworks from getArtistBio",
          "items": {
            "type": "object",
            "properties": {
              "id": { "type": "string" },
              "title": { "type": "string" },
              "imageUrl": { "type": "string" }
            },
            "required": ["id", "title"]
          }
        }
      },
      "required": ["artistName"]
    },
    "MapPinOverlay": {
      "type": "object",
      "description": "Interactive map pin cluster overlay",
      "properties": {
        "title": { "type": "string", "description": "Overlay title" },
        "centerLatitude": { "type": "number", "description": "Center latitude" },
        "centerLongitude": { "type": "number", "description": "Center longitude" },
        "zoomLevel": { "type": "number", "description": "Map zoom level" },
        "pins": {
          "type": "array",
          "description": "Map pins",
          "items": {
            "type": "object",
            "properties": {
              "id": { "type": "string" },
              "title": { "type": "string" },
              "latitude": { "type": "number" },
              "longitude": { "type": "number" },
              "category": { "type": "string" }
            },
            "required": ["id", "title", "latitude", "longitude"]
          }
        }
      },
      "required": ["title", "pins"]
    }
  },
  "functions": {
    "focusMap": {
      "description": "Focus the map on given coordinates",
      "parameters": {
        "type": "object",
        "properties": {
          "latitude": { "type": "number" },
          "longitude": { "type": "number" },
          "title": { "type": "string" }
        },
        "required": ["latitude", "longitude"]
      }
    },
    "openSpotDetail": {
      "description": "Open the detail view for a specific spot",
      "parameters": {
        "type": "object",
        "properties": {
          "spotId": { "type": "string" }
        },
        "required": ["spotId"]
      }
    },
    "openGoogleMapsRoute": {
      "description": "Open a walking tour route in Google Maps",
      "parameters": {
        "type": "object",
        "properties": {
          "url": { "type": "string" },
          "tourTitle": { "type": "string" }
        },
        "required": ["url"]
      }
    }
  }
}
""".trimIndent()
