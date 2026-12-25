// Jarvis-Worker-Pro-v23-Agentic-Suite.js
// Cloudflare Worker for JARVIS AI Pro:
// 1. Multi-Step Chained Workflows + Fail-Safe Retry Actions
// 2. Proactive Battery/Screen/Clipboard Context Awareness
// 3. Deeper KV_MEMORY (Facts, Preferences, Aliases & Custom Voice Routines)
// 4. Concise Natural Voice-Mode Output + Barge-In Ready
// 5. Honest Real-Execution Protocol

const ACTIVE_TEXT_MODEL = "@cf/meta/llama-3.3-70b-instruct-fp8-fast";

export default {
  async fetch(request, env, ctx) {
    const corsHeaders = {
      "Access-Control-Allow-Origin": "*",
      "Access-Control-Allow-Methods": "POST, OPTIONS",
      "Access-Control-Allow-Headers": "Content-Type, Authorization"
    };


    if (request.method === "OPTIONS") {
      return new Response(null, { headers: corsHeaders });
    }

    const requestPath = new URL(request.url).pathname;
    if (request.method === "POST" && (requestPath === "/tts" || requestPath === "/tts/v2")) {
      if (requestPath === "/tts/v2") {
        const authorization = request.headers.get("Authorization") || "";
        if (!/^Bearer\s+\S+$/.test(authorization)) {
          return new Response(JSON.stringify({ success: false, error: "JARVIS sign-in required" }), {
            status: 401, headers: { ...corsHeaders, "Content-Type": "application/json", "Cache-Control": "no-store" }
          });
        }
        const authResponse = await fetch("https://jarvis-auth-api.vishal1604422.workers.dev/auth/me", {
          headers: { Authorization: authorization }
        });
        const authData = authResponse.ok ? await authResponse.json().catch(() => null) : null;
        if (!authData || !authData.success || !authData.user || !authData.user.id) {
          return new Response(JSON.stringify({ success: false, error: "JARVIS session is invalid or expired" }), {
            status: 401, headers: { ...corsHeaders, "Content-Type": "application/json", "Cache-Control": "no-store" }
          });
        }
      }
      try {
        if (!env.ELEVENLABS_API_KEY) return new Response(JSON.stringify({ success: false, error: "Voice service is not configured" }), { status: 503, headers: { ...corsHeaders, "Content-Type": "application/json" } });
        const ttsBody = await request.json();
        const speechText = String(ttsBody.text || "").trim();
        if (!speechText) return new Response(JSON.stringify({ success: false, error: "Text is required" }), { status: 400, headers: { ...corsHeaders, "Content-Type": "application/json" } });
        if (speechText.length > 2500) return new Response(JSON.stringify({ success: false, error: "Text is too long" }), { status: 413, headers: { ...corsHeaders, "Content-Type": "application/json" } });
        if (env.KV_MEMORY) {
          const ip = request.headers.get("CF-Connecting-IP") || "unknown";
          const rateKey = "elevenlabs_tts_rate_" + ip;
          const now = Date.now();
          let rate = { count: 0, resetAt: now + 60000 };
          try { const saved = await env.KV_MEMORY.get(rateKey); if (saved) rate = JSON.parse(saved); } catch (e) {}
          if (rate.resetAt <= now) rate = { count: 0, resetAt: now + 60000 };
          if (rate.count >= 12) return new Response(JSON.stringify({ success: false, error: "Voice request limit reached; try again shortly" }), { status: 429, headers: { ...corsHeaders, "Content-Type": "application/json", "Retry-After": "60" } });
          rate.count += 1;
          await env.KV_MEMORY.put(rateKey, JSON.stringify(rate), { expirationTtl: 120 });
        }
        const voiceId = "WUgmmuDCpFXQ4z0NUUYX";
        let voiceResponse = null;
        let providerMessage = "";
        for (let attempt = 0; attempt < 3; attempt++) {
          voiceResponse = await fetch("https://api.elevenlabs.io/v1/text-to-speech/" + voiceId + "?output_format=mp3_44100_128", {
            method: "POST",
            headers: { "xi-api-key": env.ELEVENLABS_API_KEY, "Content-Type": "application/json", "Accept": "audio/mpeg" },
            body: JSON.stringify({ text: speechText, model_id: "eleven_multilingual_v2", voice_settings: {
              stability: 0.58, similarity_boost: 0.82, style: 0.15,
              speed: Math.min(1.05, Math.max(0.85, Number(ttsBody.speed) || 1.0)),
              use_speaker_boost: true
            } })
          });
          if (voiceResponse.ok) break;
          const status = voiceResponse.status;
          providerMessage = (await voiceResponse.text()).slice(0, 500);
          console.warn("[JARVIS TTS] ElevenLabs request failed", JSON.stringify({
            status, attempt: attempt + 1, details: providerMessage.slice(0, 180)
          }));
          if (status >= 500 && status <= 599 && attempt < 2) {
            await new Promise(resolve => setTimeout(resolve, 350 * (attempt + 1)));
            continue;
          }
          return new Response(JSON.stringify({
            success: false, error: "Voice provider request failed",
            providerStatus: status, details: providerMessage
          }), {
            status: status === 429 ? 429 : status === 402 ? 402 : 502,
            headers: { ...corsHeaders, "Content-Type": "application/json", "Cache-Control": "no-store" }
          });
        }
        if (!voiceResponse || !voiceResponse.ok) {
          return new Response(JSON.stringify({
            success: false, error: "Voice provider request failed",
            providerStatus: voiceResponse ? voiceResponse.status : 502,
            details: providerMessage
          }), {
            status: 502,
            headers: { ...corsHeaders, "Content-Type": "application/json", "Cache-Control": "no-store" }
          });
        }
        return new Response(await voiceResponse.arrayBuffer(), { status: 200, headers: { ...corsHeaders, "Content-Type": "audio/mpeg", "Cache-Control": "no-store" } });
      } catch (error) {
        return new Response(JSON.stringify({ success: false, error: "Voice request failed" }), { status: 500, headers: { ...corsHeaders, "Content-Type": "application/json" } });
      }
    }

    if (request.method !== "POST") {
      return new Response(JSON.stringify({ success: false, error: "Method Not Allowed" }), {
        status: 405,
        headers: { ...corsHeaders, "Content-Type": "application/json" }
      });
    }

    try {
      const body = await request.json();
      const rawUserId = body.userId ? String(body.userId) : "default_user";
      const userId = rawUserId.split(" ").join("_");
      const kvKey = "jarvis_mem_" + userId;
      const routinesKey = "jarvis_routines_" + userId;

      if (body.memoryAction) {
        const kvAvailable = Boolean(env.KV_MEMORY);
        let memories = [];
        if (kvAvailable) {
          const rawMem = await env.KV_MEMORY.get(kvKey);
          if (rawMem) {
            try { memories = JSON.parse(rawMem); } catch (e) { memories = []; }
          }
        }

        if (body.memoryAction === "list") {
          return new Response(JSON.stringify({ success: true, memories, kvConfigured: kvAvailable }), {
            headers: { ...corsHeaders, "Content-Type": "application/json" }
          });
        }

        if (body.memoryAction === "add" && body.memoryItem) {
          memories.push(String(body.memoryItem).trim());
          if (memories.length > 50) memories = memories.slice(-50);
          if (kvAvailable) await env.KV_MEMORY.put(kvKey, JSON.stringify(memories));
          return new Response(JSON.stringify({ success: true, memories, kvConfigured: kvAvailable }), {
            headers: { ...corsHeaders, "Content-Type": "application/json" }
          });
        }

        if (body.memoryAction === "delete" && typeof body.memoryIndex === "number") {
          memories.splice(body.memoryIndex, 1);
          if (kvAvailable) await env.KV_MEMORY.put(kvKey, JSON.stringify(memories));
          return new Response(JSON.stringify({ success: true, memories, kvConfigured: kvAvailable }), {
            headers: { ...corsHeaders, "Content-Type": "application/json" }
          });
        }
      }

      const userMessage = String(body.message || "").trim();
      const language = body.language || "mix";
      const personality = body.personality || "boss";
      const voiceMode = Boolean(body.voiceMode);
      const screenContext = String(body.screenContext || "").trim();
      const clipboardContext = String(body.clipboardContext || "").trim();
      const telemetryContext = String(body.telemetry || "").trim();
      const wantStream = Boolean(body.stream);
      const history = Array.isArray(body.history) ? body.history.slice(-12) : [];
      const attachments = Array.isArray(body.attachments) ? body.attachments : [];

      if (!userMessage && attachments.length === 0) {
        return new Response(JSON.stringify({ success: false, error: "Empty message" }), {
          status: 400,
          headers: { ...corsHeaders, "Content-Type": "application/json" }
        });
      }

      // Check Custom Alias creation
      const aliasSetMatch = userMessage.match(/^(?:set\s+alias|alias\s+set|alias)\s+([a-zA-Z0-9_ \u0900-\u097F]{2,25})\s*(?:=|to|is)\s*(.+)$/i);
      if (aliasSetMatch) {
        const aKey = aliasSetMatch[1].trim();
        const aVal = aliasSetMatch[2].trim();
        const confirmText = "Alias save kar diya hai Boss: " + aKey + " ab " + aVal + " ke liye kaam karega.";
        return new Response(JSON.stringify({
          success: true,
          reply: confirmText,
          voiceReply: confirmText,
          action: { type: "set_alias", aliasKey: aKey, aliasValue: aVal },
          actions: [{ type: "set_alias", aliasKey: aKey, aliasValue: aVal }]
        }), {
          headers: { ...corsHeaders, "Content-Type": "application/json" }
        });
      }

      // Check Custom Routine creation: e.g. "Jab main boloon 'reel shoot mode', to torch on kar dena aur volume full kar dena"
      const routineCreateMatch = userMessage.match(/^(?:jab\s+main\s+bol(?:oo|u)n|when\s+i\s+say|create\s+routine|routine\s+banao)\s+["']?([^"',]{2,35})["']?\s*(?:,|to|then|tab)\s*(.+)$/i);
      if (routineCreateMatch) {
        const triggerPhrase = routineCreateMatch[1].trim().toLowerCase();
        const routineCmdsText = routineCreateMatch[2].trim();
        const routineSteps = detectChainedPhoneActions(routineCmdsText);
        if (routineSteps.length > 0) {
          let customRoutines = {};
          if (env.KV_MEMORY) {
            try {
              const rawR = await env.KV_MEMORY.get(routinesKey);
              if (rawR) customRoutines = JSON.parse(rawR);
            } catch (e) {}
            customRoutines[triggerPhrase] = routineSteps;
            await env.KV_MEMORY.put(routinesKey, JSON.stringify(customRoutines));
          }
          const okMsg = "Custom routine '" + triggerPhrase + "' save kar diya hai Boss (" + routineSteps.length + " steps).";
          return new Response(JSON.stringify({
            success: true,
            reply: okMsg,
            voiceReply: okMsg,
            action: { type: "save_routine", trigger: triggerPhrase, steps: routineSteps },
            actions: [{ type: "save_routine", trigger: triggerPhrase, steps: routineSteps }]
          }), {
            headers: { ...corsHeaders, "Content-Type": "application/json" }
          });
        }
      }

      // Load KV_MEMORY facts & saved custom routines
      let savedMemories = [];
      let customRoutines = {};
      if (env.KV_MEMORY) {
        try {
          const rawMem = await env.KV_MEMORY.get(kvKey);
          if (rawMem) savedMemories = JSON.parse(rawMem);
        } catch (e) {}
        try {
          const rawR = await env.KV_MEMORY.get(routinesKey);
          if (rawR) customRoutines = JSON.parse(rawR);
        } catch (e) {}

        const autoFact = extractAutoMemoryFact(userMessage);
        if (autoFact && !savedMemories.includes(autoFact)) {
          savedMemories.push(autoFact);
          if (savedMemories.length > 50) savedMemories = savedMemories.slice(-50);
          await env.KV_MEMORY.put(kvKey, JSON.stringify(savedMemories));
        }
      }

      // Check if user triggered a saved custom routine
      const lowerMsg = userMessage.toLowerCase();
      let actionList = [];
      for (const [trig, steps] of Object.entries(customRoutines)) {
        if (trig && lowerMsg.includes(trig) && Array.isArray(steps)) {
          actionList = steps.slice();
          break;
        }
      }

      // Otherwise parse single or multi-step chained commands
      if (actionList.length === 0) {
        actionList = detectChainedPhoneActions(userMessage);
      }
      const primaryAction = actionList.length > 0 ? actionList[0] : null;

      let imageBase64Array = null;
      let attachmentContext = "";

      for (const att of attachments) {
        if (att.type && att.type.startsWith("image/") && att.dataUrl) {
          const b64 = att.dataUrl.split(",")[1];
          if (b64) {
            const binary = atob(b64);
            const bytes = new Uint8Array(binary.length);
            for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
            imageBase64Array = Array.from(bytes);
          }
        } else if (att.textContent) {
          attachmentContext += "\n[Attached File: " + att.name + "]\n" + att.textContent.slice(0, 12000) + "\n";
        }
      }

      const langInstruction = "ALWAYS write 100% in natural Roman Hinglish (Hindi words written in English A-Z letters, like 'haan yaar', 'kya scene hai', 'bilkul', 'samajh gaya'). NEVER write Hindi in Devanagari script and NEVER use stiff bookish Hindi words.";

      const personaInstruction = "Talk like a real, friendly, normal human buddy with genuine emotion, natural warmth, and casual conversational flow. NEVER sound like a robot or customer-care bot, and NEVER say robotic lines like 'bataiye main aapki kya madad karun' or 'how may I help you'. When someone just says hi or hello, reply casually like 'Heyy! Kya haal hai, kya chal raha hai?'";

      const voiceStyleRule = voiceMode
        ? "VOICE MODE ACTIVE: Keep replies short (1-3 crisp sentences), conversational, and free of markdown asterisks or awkward symbols."
        : "Keep responses well-structured, concise, and helpful.";

      const memText = savedMemories.length ? "User Long-Term Memories:\n- " + savedMemories.join("\n- ") : "";
      const screenText = screenContext ? "Current Active Phone Screen Text:\n" + screenContext.slice(0, 2200) : "";
      const clipText = clipboardContext ? "Recent Clipboard Content:\n" + clipboardContext.slice(0, 800) : "";
      const diagText = telemetryContext ? "Live Device Telemetry:\n" + telemetryContext : "";

      const linkAndTruthRules = [
        "CRITICAL LINK & HONESTY RULES:",
        "1. NEVER invent or guess YouTube video IDs (like youtube.com/watch?v=xyz) or unverified URLs. Always use real YouTube search URLs: https://www.youtube.com/results?search_query=...",
        "2. NEVER falsely claim an app opened or a call succeeded before Android verifies it. Never say 'koshish kar raha hoon'.",
        "3. If the user asks to summarize the current screen or clipboard and copy it, write the crisp summary cleanly so the client clipboard action copies your exact reply."
      ].join("\n");

      const queuedNote = actionList.length
        ? "Queued Multi-Step Device Actions (" + actionList.length + " steps): " + JSON.stringify(actionList) + " — Acknowledge concisely in 1 short sentence."
        : "";

      const generalAndFutureRules = [
        "UNIVERSAL TASK & FUTURE/HISTORY CONTINUITY RULES:",
        "1. Answer ANY question or task the user asks—whether coding, study/BCA/math/science, writing, planning, general knowledge, screen/file analysis, or phone automation. Never refuse a general question or task just because it is outside a narrow template.",
        "2. Track and recall both past conversation context AND any future plans, goals, upcoming events, or scheduled tasks mentioned by the user (and save explicit 'yaad rakhna / future plan' items into KV_MEMORY).",
        "3. If a device action is queued, execute it honestly via the Android bridge without faking completion before execution; if no device action is needed, give a complete, accurate, direct answer to the user's question."
      ].join("\n");

      const systemPrompt = [
        "You are JARVIS AI Pro, a proactive, multi-step personal AI assistant on Android.",
        personaInstruction,
        langInstruction,
        voiceStyleRule,
        linkAndTruthRules,
        generalAndFutureRules,
        memText,
        diagText,
        screenText,
        clipText,
        queuedNote
      ].filter(Boolean).join("\n");

      if (imageBase64Array && env.AI) {
        const visionRes = await env.AI.run("@cf/llava-v1.5-7b", {
          prompt: systemPrompt + "\n\nUser: " + (userMessage || "Analyze this screen/image concisely."),
          image: imageBase64Array
        });
        const replyText = visionRes.description || visionRes.response || "Screen analyze ho gayi hai Boss.";
        return new Response(JSON.stringify({
          success: true,
          reply: replyText,
          voiceReply: replyText,
          action: primaryAction,
          actions: actionList
        }), {
          headers: { ...corsHeaders, "Content-Type": "application/json" }
        });
      }

      const messages = [{ role: "system", content: systemPrompt }];
      for (const h of history) {
        if (h && (h.role === "user" || h.role === "assistant") && h.text) {
          messages.push({ role: h.role, content: String(h.text) });
        }
      }
      messages.push({ role: "user", content: userMessage + attachmentContext });

      if (!env.AI) {
        const fallbackReply = actionList.length
          ? "Multi-step command run kar raha hoon Boss."
          : "Cloudflare AI binding 'AI' set nahi hai.";
        return new Response(JSON.stringify({
          success: true,
          reply: fallbackReply,
          voiceReply: fallbackReply,
          action: primaryAction,
          actions: actionList
        }), {
          headers: { ...corsHeaders, "Content-Type": "application/json" }
        });
      }

      if (wantStream) {
        const aiStream = await env.AI.run(ACTIVE_TEXT_MODEL, {
          messages,
          stream: true
        });

        const encoder = new TextEncoder();
        const decoder = new TextDecoder();
        let fullReply = "";

        const transformStream = new TransformStream({
          async transform(chunk, controller) {
            const textChunk = decoder.decode(chunk, { stream: true });
            const lines = textChunk.split("\n");
            for (const line of lines) {
              if (line.startsWith("data: ")) {
                const dataPart = line.slice(6).trim();
                if (dataPart === "[DONE]") continue;
                try {
                  const parsed = JSON.parse(dataPart);
                  if (parsed.response) {
                    fullReply += parsed.response;
                    const evt = JSON.stringify({ type: "chunk", text: parsed.response });
                    controller.enqueue(encoder.encode("data: " + evt + "\n\n"));
                  }
                } catch (e) {}
              }
            }
          },
          flush(controller) {
            const finalClean = fullReply.trim() || "Done.";
            const doneEvt = JSON.stringify({
              type: "done",
              reply: finalClean,
              voiceReply: finalClean,
              action: primaryAction,
              actions: actionList
            });
            controller.enqueue(encoder.encode("data: " + doneEvt + "\n\n"));
          }
        });

        return new Response(aiStream.pipeThrough(transformStream), {
          headers: {
            ...corsHeaders,
            "Content-Type": "text/event-stream",
            "Cache-Control": "no-cache"
          }
        });
      }

      const aiRes = await env.AI.run(ACTIVE_TEXT_MODEL, { messages });
      const finalReply = (aiRes.response || "Done.").trim();

      return new Response(JSON.stringify({
        success: true,
        reply: finalReply,
        voiceReply: finalReply,
        action: primaryAction,
        actions: actionList
      }), {
        headers: { ...corsHeaders, "Content-Type": "application/json" }
      });

    } catch (err) {
      return new Response(JSON.stringify({
        success: false,
        error: err.message || "Worker internal error"
      }), {
        status: 500,
        headers: { ...corsHeaders, "Content-Type": "application/json" }
      });
    }
  }
};

function extractAutoMemoryFact(msg) {
  const raw = String(msg || "").trim();
  if (/^(?:yaad\s+rakhna|remember\s+that|save\s+memory|note\s+karo|yaad\s+rakhna)\s+/i.test(raw)) {
    return raw.replace(/^(?:yaad\s+rakhna|remember\s+that|save\s+memory|note\s+karo|yaad\s+rakhna)\s+/i, "").trim();
  }
  return "";
}

// Multi-step command splitter + fail-safe waits between steps
function detectChainedPhoneActions(fullMsg) {
  const raw = String(fullMsg || "").trim();
  if (!raw) return [];

  // Check special compound summary + copy command first
  const lower = raw.toLowerCase();
  if ((lower.includes("summary") || lower.includes("samjhao") || lower.includes("short")) && (lower.includes("clipboard") || lower.includes("copy"))) {
    return [{ type: "copy_reply_to_clipboard" }];
  }

  // Split chained clauses separated by " aur ", " and ", " then ", " uske baad ", or commas
  // Avoid splitting inside quotes
  const parts = raw
    .split(/\s*(?:,|(?:\s+(?:aur|and|then|uske\s+baad|phir|||\s+)\s+))\s*/i)
    .map(s => s.trim())
    .filter(Boolean);

  if (parts.length > 1) {
    const combined = [];
    for (let i = 0; i < parts.length; i++) {
      const subActions = detectSingleCommandActions(parts[i]);
      if (subActions.length > 0) {
        if (combined.length > 0) {
          combined.push({ type: "wait", ms: 1200 });
        }
        combined.push(...subActions);
      }
    }
    if (combined.length > 0) return combined;
  }

  return detectSingleCommandActions(raw);
}

function detectSingleCommandActions(msg) {
  const raw = String(msg || "").trim();
  const lower = raw.toLowerCase();
  const actions = [];

  if (lower.includes("study mode") || lower.includes("focus mode")) {
    actions.push({ type: "set_volume", mode: "mute" });
    actions.push({ type: "wait", ms: 600 });
    actions.push({ type: "open_app_name", appName: "Notes" });
    return actions;
  }

  if (lower.includes("night mode") || lower.includes("sleep mode")) {
    actions.push({ type: "toggle_flashlight", state: "off" });
    actions.push({ type: "set_volume", mode: "mute" });
    actions.push({ type: "set_alarm", time: "7:00 am" });
    return actions;
  }

  // Exact Volume Percentage (e.g., "volume 40% kar do" / "volume 80 percent")
  const volPctMatch = lower.match(/(?:volume|aawaz)\s*(?:ko)?\s*(\d{1,3})\s*(?:%|percent)/i);
  if (volPctMatch) {
    const pct = Math.max(0, Math.min(100, parseInt(volPctMatch[1], 10)));
    actions.push({ type: "set_volume_percent", percent: pct });
    return actions;
  }

  // Maps / Navigation
  const navMatch = raw.match(/(?:navigate\s+to|route\s+to|direction\s+to|rasta\s+dikhao)\s+(.+)/i);
  if (navMatch) {
    const dest = encodeURIComponent(navMatch[1].trim());
    actions.push({ type: "open_app", url: "https://www.google.com/maps/dir/?api=1&destination=" + dest });
    return actions;
  }

  // Google Search
  const googleMatch = raw.match(/(?:google\s+(?:par|pe)\s+search\s+karo|search\s+on\s+google)\s+(.+)/i);
  if (googleMatch) {
    const q = encodeURIComponent(googleMatch[1].trim());
    actions.push({ type: "open_app", url: "https://www.google.com/search?q=" + q });
    return actions;
  }

  // YouTube Search in chained clause (e.g. "'lo-fi beats' search karo")
  const ytClauseMatch = raw.match(/^["']?(.+?)["']?\s+(?:youtube\s+(?:par|pe)\s+)?(?:search\s+karo|search|chalao|play)$/i);
  if (ytClauseMatch && !lower.includes("google")) {
    const q = encodeURIComponent(ytClauseMatch[1].trim());
    actions.push({ type: "open_app", url: "https://www.youtube.com/results?search_query=" + q });
    return actions;
  }

  // Direct domain / website open
  const domainMatch = raw.match(/\b([a-z0-9-]+(?:\.[a-z0-9-]+)+)\b/i);
  if (domainMatch && (lower.includes("open") || lower.includes("kholo") || lower.includes("website"))) {
    const dom = domainMatch[1].trim();
    actions.push({ type: "open_app", url: "https://" + dom });
    return actions;
  }

  // WhatsApp Number Direct
  const waNumMatch = raw.match(/(?:whatsapp)\s+(?:msg|message|bhejo)\s+(\+?\d{10,13})\s+(.+)/i);
  if (waNumMatch) {
    const num = waNumMatch[1].replace(/[^0-9]/g, "");
    actions.push({ type: "send_whatsapp", recipient: num, text: waNumMatch[2].trim() });
    return actions;
  }

  // WhatsApp Contact Message
  const waMsgMatch1 = raw.match(/(?:whatsapp)\s+(?:par|pe)\s+([a-zA-Z0-9 ]{2,25})\s+ko\s+(?:message|msg|likho|bhejo)\s*(.+)?/i);
  if (waMsgMatch1) {
    actions.push({ type: "send_whatsapp", recipient: waMsgMatch1[1].trim(), text: (waMsgMatch1[2] || "").trim() });
    return actions;
  }
  const waMsgMatch2 = raw.match(/^([a-zA-Z0-9 ]{2,25})\s+(?:ko)\s+(?:whatsapp)\s+(?:par|pe)?\s*(?:message|msg|likho|bhejo)\s*(.+)?/i);
  if (waMsgMatch2) {
    actions.push({ type: "send_whatsapp", recipient: waMsgMatch2[1].trim(), text: (waMsgMatch2[2] || "").trim() });
    return actions;
  }

  // Torch / Flashlight (Check OFF strictly before ON)
  if (lower.includes("flashlight") || lower.includes("torch") || lower.includes("light")) {
    if (/\b(?:off|band|bujha|close|disable)\b/i.test(lower)) {
      actions.push({ type: "toggle_flashlight", state: "off" });
      return actions;
    }
    if (/\b(?:on|chalu|jalao|start|open|enable)\b/i.test(lower)) {
      actions.push({ type: "toggle_flashlight", state: "on" });
      return actions;
    }
  }

  // Call Someone
  if (!lower.includes("end") && !lower.includes("cut") && !lower.includes("kaat")) {
    const callPrefixMatch = raw.match(/^(.{2,32}?)\s+(?:ko)\s+(?:call|phone)\s*(?:karo|lagao|laga\s*do)?$/i);
    if (callPrefixMatch) {
      const targetName = callPrefixMatch[1].replace(/^(?:jarvis|hey)\s+/i, "").trim();
      if (targetName) {
        actions.push({ type: "call", target: targetName });
        return actions;
      }
    }
    const callSuffixMatch = raw.match(/(?:call|phone)\s+(?:karo|lagao|laga\s*do|to)?\s*([^\r\n]{2,32})/i);
    if (callSuffixMatch) {
      const targetName = callSuffixMatch[1].trim()
        .replace(/^(?:ko|ke|ka|ki|to)\s+/i, "")
        .replace(/\s+(?:ko|ke|ka|ki|karo|lagao|laga\s*do|phone|call)$/i, "")
        .trim();
      if (targetName) {
        actions.push({ type: "call", target: targetName });
        return actions;
      }
    }
  }

  // Smart Reminder in minutes (e.g. "10 min baad yaad dilana paani peena")
  const remMatch = raw.match(/(\d{1,3})\s*(?:min|minute|minutes|mins)\s*(?:baad|mein|ke\s+baad)\s*(?:yaad\s+dilana|remind|reminder|alert)?\s*(.*)/i);
  if (remMatch) {
    const mins = Math.max(1, Math.min(1440, parseInt(remMatch[1], 10)));
    const lbl = (remMatch[2] || "JARVIS Reminder").trim();
    actions.push({ type: "set_reminder", label: lbl, minutes: mins });
    return actions;
  }

  // Alarm
  if (lower.includes("alarm")) {
    const timeMatch = raw.match(/(\d{1,2}(?::\d{2})?\s*(?:am|pm|baje|subah|sham|raat)?)/i);
    actions.push({ type: "set_alarm", time: timeMatch ? timeMatch[1].trim() : "" });
    return actions;
  }

  // Camera
  if ((lower.includes("open") || lower.includes("kholo")) && lower.includes("camera")) {
    actions.push({ type: "open_camera" });
    return actions;
  }

  // Scroll / Swipe
  if (lower.includes("scroll") || lower.includes("swipe")) {
    if (lower.includes("up") || lower.includes("upar")) actions.push({ type: "scroll", direction: "up" });
    else if (lower.includes("left") || lower.includes("baye")) actions.push({ type: "scroll", direction: "left" });
    else if (lower.includes("right") || lower.includes("daye")) actions.push({ type: "scroll", direction: "right" });
    else actions.push({ type: "scroll", direction: "down" });
    return actions;
  }

  // Global Actions
  if (lower === "back" || lower === "go back" || lower === "piche jao") {
    actions.push({ type: "global_action", command: "back" });
    return actions;
  }
  if (lower === "home" || lower === "go home" || lower === "home screen") {
    actions.push({ type: "global_action", command: "home" });
    return actions;
  }
  if (lower.includes("recent")) {
    actions.push({ type: "global_action", command: "recent" });
    return actions;
  }
  if (lower.includes("notification")) {
    actions.push({ type: "global_action", command: "notifications" });
    return actions;
  }
  if (lower.includes("screenshot")) {
    actions.push({ type: "global_action", command: "screenshot" });
    return actions;
  }
  if (lower.includes("lock screen") || lower.includes("screen lock")) {
    actions.push({ type: "global_action", command: "lock" });
    return actions;
  }

  // Volume
  if (lower.includes("volume") || lower.includes("aawaz")) {
    if (lower.includes("up") || lower.includes("badha") || lower.includes("full") || lower.includes("max") || lower.includes("tez")) {
      actions.push({ type: "set_volume", mode: "up" });
      return actions;
    }
    if (lower.includes("down") || lower.includes("kam") || lower.includes("ghata")) {
      actions.push({ type: "set_volume", mode: "down" });
      return actions;
    }
    if (lower.includes("mute") || lower.includes("silent") || lower.includes("band")) {
      actions.push({ type: "set_volume", mode: "mute" });
      return actions;
    }
  }

  // Click on screen text
  const clickMatch = raw.match(/(?:click|tap|press|dabao|click\s+karo)\s+(?:on\s+|par\s+)?["']?([^"']{1,40})["']?$/i);
  if (clickMatch) {
    actions.push({ type: "click_text", text: clickMatch[1].trim() });
    return actions;
  }

  // Type text
  const typeMatch = raw.match(/(?:type|likho|type\s+karo)\s+["']?(.{1,120})["']?$/i);
  if (typeMatch) {
    actions.push({ type: "type_text", text: typeMatch[1].trim() });
    return actions;
  }

  // Open App
  const openSuffixMatch = raw.match(/^(?:open|launch|chalu\s+karo|kholo|chalao)\s+([^\r\n]{2,32})$/i);
  if (openSuffixMatch) {
    actions.push({ type: "open_app_name", appName: openSuffixMatch[1].trim() });
    return actions;
  }
  const openPrefixMatch = raw.match(/^([^\r\n]{2,32}?)\s+(?:open\s+karo|kholo|khol\s*do|chalu\s+karo|chalao)$/i);
  if (openPrefixMatch) {
    const appCandidate = openPrefixMatch[1].replace(/^(?:jarvis|hey)\s+/i, "").trim();
    if (appCandidate && !/^(?:torch|flashlight|light)$/i.test(appCandidate)) {
      actions.push({ type: "open_app_name", appName: appCandidate });
      return actions;
    }
  }

  return actions;
}

