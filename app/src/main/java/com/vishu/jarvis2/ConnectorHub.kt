package com.vishu.jarvis2

import android.content.Context

/**
 * Central catalogue and secure credential registration for JARVIS integrations.
 * Only AI providers currently routed by Llm are marked connected after a working
 * credential has been saved. Other services remain setup-required until their
 * OAuth/API adapter and backend callback are implemented.
 */
object ConnectorHub {
    data class Connector(
        val id: String,
        val name: String,
        val detail: String,
        val category: String,
        val providerId: String = "",
        val setupUrl: String = "",
        val freeInfo: String = ""
    )

    val connectors = listOf(
        // Public APIs with free access and no API key. Usage policies still apply.
        Connector("openmeteo", "Open-Meteo", "Weather forecasts, air quality and historical weather", "Free APIs", setupUrl = "https://open-meteo.com/en/docs", freeInfo = "FREE API · NO KEY · non-commercial limits"),
        Connector("nominatim", "OpenStreetMap Nominatim", "Address search and reverse geocoding", "Free APIs", setupUrl = "https://operations.osmfoundation.org/policies/nominatim/", freeInfo = "FREE API · NO KEY · max 1 request/sec"),
        Connector("frankfurter", "Frankfurter", "Foreign exchange reference rates", "Free APIs", setupUrl = "https://frankfurter.dev/", freeInfo = "FREE API · NO KEY · public rate data"),
        Connector("nagerdate", "Nager.Date", "Public holidays by country and year", "Free APIs", setupUrl = "https://date.nager.at/Api", freeInfo = "FREE API · NO KEY"),
        Connector("zippopotam", "Zippopotam.us", "Postal-code lookup and place details", "Free APIs", setupUrl = "https://api.zippopotam.us/", freeInfo = "FREE API · NO KEY"),
        Connector("wikipedia", "Wikipedia REST API", "Article summaries and encyclopedia content", "Free APIs", setupUrl = "https://en.wikipedia.org/api/rest_v1/", freeInfo = "FREE API · NO KEY · usage policy applies"),
        Connector("openlibrary", "Open Library", "Book search, editions and author data", "Free APIs", setupUrl = "https://openlibrary.org/developers/api", freeInfo = "FREE API · NO KEY · fair-use limits"),
        Connector("jsonplaceholder", "JSONPlaceholder", "Demo REST API for testing and prototypes", "Free APIs", setupUrl = "https://jsonplaceholder.typicode.com/guide/", freeInfo = "FREE API · NO KEY · test data only"),
        Connector("dummyjson", "DummyJSON", "Mock products, users and test data", "Free APIs", setupUrl = "https://dummyjson.com/docs", freeInfo = "FREE API · NO KEY · mock data only"),
        Connector("restcountries", "REST Countries", "Country names, flags, currencies and languages", "Free APIs", setupUrl = "https://restcountries.com/", freeInfo = "FREE API · NO KEY · public data"),
        Connector("usgs-earthquakes", "USGS Earthquakes", "Live earthquake events and seismic feeds", "Free APIs", setupUrl = "https://earthquake.usgs.gov/fdsnws/event/1/", freeInfo = "FREE API · NO KEY · public data"),
        Connector("sunrise-sunset", "Sunrise-Sunset", "Sunrise, sunset and daylight times by coordinates", "Free APIs", setupUrl = "https://sunrise-sunset.org/api", freeInfo = "FREE API · NO KEY · fair-use limits"),
        Connector("ipify", "ipify", "Public IP address lookup", "Free APIs", setupUrl = "https://www.ipify.org/", freeInfo = "FREE API · NO KEY"),
        Connector("randomuser", "Random User", "Generate sample user profiles for testing", "Free APIs", setupUrl = "https://randomuser.me/documentation", freeInfo = "FREE API · NO KEY · generated test data"),
        Connector("dog-ceo", "Dog CEO API", "Random dog images and breed lists", "Free APIs", setupUrl = "https://dog.ceo/dog-api/", freeInfo = "FREE API · NO KEY"),
        Connector("pokeapi", "PokéAPI", "Pokémon species, abilities and game data", "Free APIs", setupUrl = "https://pokeapi.co/docs/v2", freeInfo = "FREE API · NO KEY · community service"),
        Connector("swapi", "SWAPI", "Star Wars films, people, planets and vehicles", "Free APIs", setupUrl = "https://swapi.dev/documentation", freeInfo = "FREE API · NO KEY"),
        Connector("tvmaze", "TVmaze", "TV shows, episodes, schedules and cast", "Free APIs", setupUrl = "https://www.tvmaze.com/api", freeInfo = "FREE API · NO KEY · rate limits apply"),
        Connector("opentdb", "Open Trivia DB", "Trivia questions by category and difficulty", "Free APIs", setupUrl = "https://opentdb.com/api_config.php", freeInfo = "FREE API · NO KEY · request limits apply"),
        Connector("dictionaryapi", "Free Dictionary API", "English word definitions and phonetics", "Free APIs", setupUrl = "https://dictionaryapi.dev/", freeInfo = "FREE API · NO KEY"),
        Connector("jokeapi", "JokeAPI", "Programming, misc and themed jokes", "Free APIs", setupUrl = "https://jokeapi.dev/", freeInfo = "FREE API · NO KEY · content filters available"),
        Connector("spaceflight-news", "Spaceflight News API", "Space industry articles and launch news", "Free APIs", setupUrl = "https://spaceflightnewsapi.net/documentation", freeInfo = "FREE API · NO KEY · fair-use limits"),
        Connector("worldbank", "World Bank Open Data", "Country indicators, population and development data", "Free APIs", setupUrl = "https://datahelpdesk.worldbank.org/knowledgebase/articles/889392-about-the-indicators-api-documentation", freeInfo = "FREE API · NO KEY · public data"),
        Connector("crossref", "Crossref", "Research papers, DOI and scholarly metadata", "Free APIs", setupUrl = "https://www.crossref.org/documentation/retrieve-metadata/rest-api/", freeInfo = "FREE API · NO KEY · polite pool via contact email"),
        Connector("gutendex", "Gutendex", "Project Gutenberg public-domain book catalogue", "Free APIs", setupUrl = "https://gutendex.com/", freeInfo = "FREE API · NO KEY · public-domain catalogue"),
        Connector("musicbrainz", "MusicBrainz", "Open music artist, release and recording database", "Free APIs", setupUrl = "https://musicbrainz.org/doc/MusicBrainz_API", freeInfo = "FREE API · NO KEY · max 1 request/sec + User-Agent"),
        Connector("itunes-search", "Apple iTunes Search", "Search music, podcasts, films and apps", "Free APIs", setupUrl = "https://developer.apple.com/library/archive/documentation/AudioVideo/Conceptual/iTuneSearchAPI/", freeInfo = "FREE API · NO KEY · request limits apply"),
        Connector("hackernews", "Hacker News API", "Live stories, comments and user profiles", "Free APIs", setupUrl = "https://github.com/HackerNews/API", freeInfo = "FREE API · NO KEY"),
        Connector("openfoodfacts", "Open Food Facts", "Food products, ingredients and nutrition labels", "Free APIs", setupUrl = "https://openfoodfacts.github.io/openfoodfacts-server/api/", freeInfo = "FREE API · NO KEY · User-Agent required"),
        Connector("openbrewerydb", "Open Brewery DB", "Brewery and venue directory data", "Free APIs", setupUrl = "https://www.openbrewerydb.org/documentation", freeInfo = "FREE API · NO KEY · public dataset"),
        Connector("artic", "Art Institute of Chicago", "Artwork, artists and museum collection search", "Free APIs", setupUrl = "https://api.artic.edu/docs/", freeInfo = "FREE API · NO KEY · public collection"),
        Connector("metmuseum", "The Met Collection API", "Metropolitan Museum artworks and images", "Free APIs", setupUrl = "https://metmuseum.github.io/", freeInfo = "FREE API · NO KEY · open-access items"),
        Connector("gdelt", "GDELT Project", "Global news monitoring and event data", "Free APIs", setupUrl = "https://www.gdeltproject.org/", freeInfo = "FREE API · NO KEY · public research data"),
        Connector("arxiv", "arXiv API", "Scientific papers, authors and research feeds", "Free APIs", setupUrl = "https://info.arxiv.org/help/api/index.html", freeInfo = "FREE API · NO KEY · request pacing applies"),
        Connector("openalex", "OpenAlex", "Scholarly works, authors and institutions", "Free APIs", setupUrl = "https://docs.openalex.org/", freeInfo = "FREE API · NO KEY · polite pool recommended"),
        Connector("wikimedia-commons", "Wikimedia Commons API", "Search openly licensed media and images", "Free APIs", setupUrl = "https://www.mediawiki.org/wiki/API:Main_page", freeInfo = "FREE API · NO KEY · attribution/licensing applies"),
        Connector("openfda", "openFDA", "Public FDA drug, device and food datasets", "Free APIs", setupUrl = "https://open.fda.gov/apis/", freeInfo = "FREE API · NO KEY · rate limits apply"),
        Connector("cdc-data", "CDC Public Data API", "Public health datasets and statistics", "Free APIs", setupUrl = "https://data.cdc.gov/", freeInfo = "FREE API · NO KEY · dataset-specific limits"),
        Connector("picsum", "Lorem Picsum", "Placeholder photos for UI and app previews", "Free APIs", setupUrl = "https://picsum.photos/", freeInfo = "FREE API · NO KEY · image service"),
        Connector("nasa", "NASA APIs", "Astronomy pictures, space data and Earth imagery", "Free APIs", setupUrl = "https://api.nasa.gov/", freeInfo = "FREE API KEY · signup required · rate limits apply"),

        // Local/offline AI runtimes. They run on the user's own device or LAN; no cloud API key.
        Connector("ollama-local", "Ollama (Offline AI)", "Run local open-source language models without cloud APIs", "Offline AI", setupUrl = "https://ollama.com/download", freeInfo = "FREE · OFFLINE · NO API KEY · local model/storage required"),
        Connector("lmstudio-local", "LM Studio (Offline AI)", "Run local models with a desktop model server", "Offline AI", setupUrl = "https://lmstudio.ai/", freeInfo = "FREE · OFFLINE · NO API KEY · desktop host required"),
        Connector("localai", "LocalAI", "Self-hosted OpenAI-compatible local model server", "Offline AI", setupUrl = "https://localai.io/", freeInfo = "FREE · OFFLINE · OPEN SOURCE · setup required"),
        Connector("gpt4all", "GPT4All", "Run supported language models locally on a computer", "Offline AI", setupUrl = "https://www.nomic.ai/gpt4all", freeInfo = "FREE · OFFLINE · NO API KEY · device resources required"),


        // 10 additional public online APIs. Public endpoints are subject to provider policies/rate limits.
        Connector("overpass", "Overpass API", "Query OpenStreetMap places and map features", "Free APIs", setupUrl = "https://wiki.openstreetmap.org/wiki/Overpass_API", freeInfo = "FREE API · NO KEY · fair-use limits · OSM attribution"),
        Connector("photon", "Photon Geocoder", "Place search, autocomplete and reverse geocoding", "Free APIs", setupUrl = "https://photon.komoot.io/", freeInfo = "FREE API · NO KEY · fair-use limits · OSM attribution"),
        Connector("osrm", "OSRM Routing", "Road routes, distance and travel-time estimates", "Free APIs", setupUrl = "https://project-osrm.org/docs/v5.24.0/api/", freeInfo = "FREE API · NO KEY · public demo fair-use"),
        Connector("met-norway", "MET Norway Weather", "Global weather forecasts and location-based conditions", "Free APIs", setupUrl = "https://api.met.no/weatherapi/locationforecast/2.0/documentation", freeInfo = "FREE API · NO KEY · identify app with User-Agent"),
        Connector("bright-sky", "Bright Sky Weather", "Weather data from Germany's DWD open data", "Free APIs", setupUrl = "https://brightsky.dev/docs/", freeInfo = "FREE API · NO KEY · DWD data terms apply"),
        Connector("postcodes-io", "Postcodes.io", "UK postcode lookup, validation and geographic data", "Free APIs", setupUrl = "https://postcodes.io/docs", freeInfo = "FREE API · NO KEY · UK postcodes only"),
        Connector("ipwhois", "ipwho.is", "IP address geolocation and network metadata", "Free APIs", setupUrl = "https://ipwho.is/", freeInfo = "FREE API · NO KEY · usage limits apply"),
        Connector("wikimedia-pageviews", "Wikimedia Pageviews", "Wikipedia article traffic and pageview statistics", "Free APIs", setupUrl = "https://doc.wikimedia.org/generated-data-platform/aqs/analytics-api/", freeInfo = "FREE API · NO KEY · public analytics data"),
        Connector("datamuse", "Datamuse Word API", "Related words, rhymes, spelling and word suggestions", "Free APIs", setupUrl = "https://www.datamuse.com/api/", freeInfo = "FREE API · NO KEY · request limits apply"),
        Connector("nws-weather", "National Weather Service API", "Weather forecasts and alerts for the United States", "Free APIs", setupUrl = "https://www.weather.gov/documentation/services-web-api", freeInfo = "FREE API · NO KEY · US coverage · User-Agent required"),

        // 10 additional offline/local tools. These need a compatible computer or local host;
        // they are catalogue entries, not active Android runtime adapters yet.
        Connector("jan-local", "Jan (Offline AI)", "Desktop app for running local language models and a local API server", "Offline AI", setupUrl = "https://jan.ai/", freeInfo = "FREE · OFFLINE · NO CLOUD KEY · desktop host and model storage required"),
        Connector("llamacpp-local", "llama.cpp", "Run quantized language models locally with an OpenAI-compatible server", "Offline AI", setupUrl = "https://github.com/ggml-org/llama.cpp", freeInfo = "FREE · OPEN SOURCE · LOCAL HOST/model required"),
        Connector("koboldcpp-local", "KoboldCpp", "Portable local LLM server with a built-in web interface", "Offline AI", setupUrl = "https://koboldcpp.net/", freeInfo = "FREE · OFFLINE · LOCAL COMPUTER and model required"),
        Connector("textgen-webui-local", "Text Generation WebUI", "Local interface and API for text-generation models", "Offline AI", setupUrl = "https://github.com/oobabooga/text-generation-webui", freeInfo = "FREE · OPEN SOURCE · LOCAL HOST and model required"),
        Connector("vllm-local", "vLLM", "High-throughput local model serving with OpenAI-compatible API", "Offline AI", setupUrl = "https://docs.vllm.ai/", freeInfo = "FREE · OPEN SOURCE · GPU/server hardware recommended"),
        Connector("whispercpp-local", "whisper.cpp", "Offline speech-to-text transcription on local hardware", "Offline AI", setupUrl = "https://github.com/ggml-org/whisper.cpp", freeInfo = "FREE · OFFLINE · LOCAL MODEL download required"),
        Connector("piper-tts-local", "Piper TTS", "Generate speech locally from text using neural voices", "Offline AI", setupUrl = "https://github.com/OHF-Voice/piper1-gpl", freeInfo = "FREE · OFFLINE · LOCAL VOICE MODELS required"),
        Connector("openwebui-local", "Open WebUI", "Self-hosted local AI chat interface for compatible model servers", "Offline AI", setupUrl = "https://docs.openwebui.com/", freeInfo = "FREE · OPEN SOURCE · LOCAL SERVER required"),
        Connector("anythingllm-local", "AnythingLLM", "Local document chat, knowledge base and RAG workspace", "Offline AI", setupUrl = "https://anythingllm.com/", freeInfo = "FREE · LOCAL MODE available · desktop/server setup required"),
        Connector("comfyui-local", "ComfyUI", "Node-based local image generation workflow engine", "Offline AI", setupUrl = "https://docs.comfy.org/", freeInfo = "FREE · OPEN SOURCE · GPU and local models recommended"),

        Connector("openai", "OpenAI / ChatGPT API", "AI models and tool calling", "Online AI", "openai", "https://platform.openai.com/api-keys"),
        Connector("gemini", "Google Gemini", "Gemini AI models", "Online AI", "gemini", "https://aistudio.google.com/app/apikey", "FREE TIER · usage limits apply"),
        Connector("anthropic", "Anthropic Claude", "Claude AI models", "Online AI", "anthropic", "https://console.anthropic.com/settings/keys"),
        Connector("openrouter", "OpenRouter", "Multiple AI models through one API", "Online AI", "openrouter", "https://openrouter.ai/keys", "FREE MODELS · 50 requests/day on free plan; paid models cost extra"),

        Connector("github", "GitHub", "Repositories, issues and code", "Development", setupUrl = "https://github.com/settings/personal-access-tokens", freeInfo = "FREE PLAN + API · rate limits apply"),
        Connector("replit", "Replit", "Development workspaces and deployments", "Development", setupUrl = "https://replit.com/account"),
        Connector("vercel", "Vercel", "Deployments and hosting", "Development", setupUrl = "https://vercel.com/account/tokens", freeInfo = "FREE HOBBY PLAN · personal/non-commercial use limits"),
        Connector("cloudflare", "Cloudflare", "Workers, APIs and cloud services", "Development", setupUrl = "https://dash.cloudflare.com/profile/api-tokens", freeInfo = "FREE PLAN · quotas apply"),
        Connector("railway", "Railway", "Backend projects and deployments", "Development", setupUrl = "https://railway.com/account/tokens"),
        Connector("supabase", "Supabase", "Database, authentication and storage", "Development", setupUrl = "https://supabase.com/dashboard/account/tokens", freeInfo = "FREE TIER · project limits apply"),
        Connector("mongodb", "MongoDB Atlas", "Database and data operations", "Development", setupUrl = "https://cloud.mongodb.com/", freeInfo = "FREE FOREVER M0 · 512 MB storage limit"),
        Connector("context7", "Context7", "Current developer documentation", "Development", setupUrl = "https://context7.com/", freeInfo = "FREE TIER · fair-use limits"),

        Connector("gmail", "Gmail", "Search, draft and send email", "Productivity", setupUrl = "https://console.cloud.google.com/", freeInfo = "FREE STANDARD API TIER · quotas apply"),
        Connector("drive", "Google Drive", "Find and manage cloud files", "Productivity", setupUrl = "https://console.cloud.google.com/", freeInfo = "FREE STANDARD API TIER · quotas apply"),
        Connector("calendar", "Google Calendar", "Events and calendar management", "Productivity", setupUrl = "https://console.cloud.google.com/", freeInfo = "FREE STANDARD API TIER · quotas apply"),
        Connector("outlook", "Microsoft Outlook", "Email and calendar", "Productivity", setupUrl = "https://entra.microsoft.com/"),
        Connector("dropbox", "Dropbox", "Cloud file management", "Productivity", setupUrl = "https://www.dropbox.com/developers"),
        Connector("notion", "Notion", "Notes and workspace", "Productivity", setupUrl = "https://www.notion.so/profile/integrations", freeInfo = "FREE API ACCESS · workspace plan limits apply"),
        Connector("monday", "monday.com", "Tasks and project boards", "Productivity", setupUrl = "https://developer.monday.com/"),

        Connector("canva", "Canva", "Designs and presentations", "Creative", setupUrl = "https://www.canva.com/developers/"),
        Connector("figma", "Figma", "UI/UX files and prototypes", "Creative", setupUrl = "https://www.figma.com/developers/"),
        Connector("magnific", "Magnific", "AI image and creative generation", "Creative", setupUrl = "https://magnific.ai/"),
        Connector("runway", "Runway", "AI video generation", "Creative", setupUrl = "https://runwayml.com/"),
        Connector("higgsfield", "Higgsfield", "AI video and branded content", "Creative", setupUrl = "https://higgsfield.ai/"),
        Connector("heygen", "HeyGen", "AI avatar and video", "Creative", setupUrl = "https://www.heygen.com/"),
        Connector("fal", "fal", "AI image, video and audio generation", "Creative", setupUrl = "https://fal.ai/"),

        Connector("tinyfish", "TinyFish", "Browser automation and website workflows", "Web & Automation", setupUrl = "https://tinyfish.ai/"),
        Connector("firecrawl", "Firecrawl", "Website search and content extraction", "Web & Automation", setupUrl = "https://www.firecrawl.dev/"),

        Connector("spotify", "Spotify", "Music and playlists", "Music", setupUrl = "https://developer.spotify.com/dashboard"),
        Connector("suno", "Suno", "AI music generation", "Music", setupUrl = "https://suno.com/"),
        Connector("wizprompt", "WizPrompt Studio", "Songwriting and music prompts", "Music", setupUrl = "https://wizprompt.studio/"),


    )

    fun autoSelect(context: Context): Boolean =
        context.applicationContext.getSharedPreferences("j", Context.MODE_PRIVATE)
            .getBoolean("connector_auto_select", true)

    fun setAutoSelect(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences("j", Context.MODE_PRIVATE)
            .edit().putBoolean("connector_auto_select", enabled).apply()
    }

    fun isAiConnected(context: Context, providerId: String): Boolean {
        if (providerId.isBlank()) return false
        return try { Llm.savedKey(providerId).isNotBlank() } catch (_: Exception) { false }
    }

    fun saveAiKey(context: Context, providerId: String, key: String): Boolean {
        val value = key.trim()
        if (value.isEmpty() || providerId.isBlank()) return false
        val provider = Llm.provs.firstOrNull { it.id == providerId } ?: return false
        if (provider.id in listOf("ollama", "lmstudio", "custom")) return false
        val prefs = context.applicationContext.getSharedPreferences("j", Context.MODE_PRIVATE)
        prefs.edit()
            .putString("key_${provider.id}", ApiKeyVault.protect(value))
            .putString("prov", provider.id)
            .putString("model", provider.model)
            .putString("base", provider.base)
            .apply()
        return true
    }

    fun saveGitHubToken(context: Context, token: String): Boolean {
        val value = token.trim()
        if (value.isBlank()) return false
        return try {
            context.applicationContext.getSharedPreferences("j", Context.MODE_PRIVATE)
                .edit().putString("github_pat_enc", ApiKeyVault.protect(value)).apply()
            true
        } catch (_: Exception) { false }
    }

    fun githubToken(context: Context): String = try {
        ApiKeyVault.reveal(context.applicationContext.getSharedPreferences("j", Context.MODE_PRIVATE)
            .getString("github_pat_enc", "").orEmpty())
    } catch (_: Exception) { "" }

    fun disconnectGitHub(context: Context) {
        context.applicationContext.getSharedPreferences("j", Context.MODE_PRIVATE).edit().remove("github_pat_enc").apply()
    }

    fun isConnected(context: Context, connector: Connector): Boolean = when {
        connector.id in listOf("gmail", "drive", "calendar") -> GoogleOAuth.connectedEmail(context).isNotBlank()
        connector.id == "github" -> githubToken(context).isNotBlank()
        connector.providerId.isNotBlank() -> isAiConnected(context, connector.providerId)
        else -> false
    }

    fun status(context: Context, connector: Connector): String = when {
        connector.id in listOf("gmail", "drive", "calendar") && isConnected(context, connector) ->
            "Connected · ${GoogleOAuth.connectedEmail(context)}"
        connector.id in listOf("gmail", "drive", "calendar") -> "Not connected · Google account needed"
        connector.id == "github" && isConnected(context, connector) -> "Connected · GitHub token saved"
        isConnected(context, connector) -> "Connected · AI provider ready"
        connector.providerId.isNotBlank() -> "Not connected · API key needed"
        connector.category == "Free APIs" -> "Catalogue added · live adapter pending"
        connector.category == "Offline AI" -> "Local runtime setup required · no cloud connection"
        else -> "Setup required · OAuth/API adapter pending"
    }
}
