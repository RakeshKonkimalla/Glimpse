import http from "node:http";
import fs from "node:fs/promises";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const PUBLIC_DIR = path.join(__dirname, "public");
const PORT = Number(process.env.PORT) || 3000;
const GEMINI_API_KEY = (process.env.GEMINI_API_KEY || "").trim();
const GEMINI_MODEL = (process.env.GEMINI_MODEL || "gemini-2.0-flash").trim();
const MAX_BODY_BYTES = 8 * 1024 * 1024; // 8 MB cap for screenshot payloads

// Static allowlist — prevents path traversal from request URLs
const STATIC_FILES = new Map([
  ["/", { file: "index.html", type: "text/html; charset=utf-8" }],
  ["/index.html", { file: "index.html", type: "text/html; charset=utf-8" }],
  ["/styles.css", { file: "styles.css", type: "text/css; charset=utf-8" }],
  ["/app.js", { file: "app.js", type: "application/javascript; charset=utf-8" }],
]);

const ALLOWED_LANGS = new Map([
  ["en", "English"],
  ["te", "Telugu"],
  ["hi", "Hindi"],
  ["ta", "Tamil"],
]);

const DEMO_RESPONSES = {
  upi: {
    en: "You are on a UPI payment confirmation screen for 1,250 rupees to FreshMart Groceries. Your bank account ending in 4821 is selected. Tap the blue Pay 1,250 button at the bottom and enter your UPI PIN to complete the payment, or tap Cancel if you want to double check the amount.",
    te: "మీరు FreshMart Groceries కు 1,250 రూపాయల UPI చెల్లింపు స్క్రీన్‌పై ఉన్నారు. 4821 తో ముగిసే మీ బ్యాంక్ ఖాతా ఎంపిక చేయబడింది. చెల్లింపు పూర్తి చేయడానికి క్రింద ఉన్న నీలం రంగు Pay 1,250 బటన్‌ను నొక్కి మీ UPI PIN నమోదు చేయండి.",
    hi: "आप FreshMart Groceries को 1,250 रुपये के UPI भुगतान स्क्रीन पर हैं। 4821 पर समाप्त होने वाला आपका बैंक खाता चुना गया है। भुगतान पूरा करने के लिए नीचे नीले Pay 1,250 बटन पर टैप करें और अपना UPI PIN दर्ज करें।",
    ta: "நீங்கள் FreshMart Groceries-க்கு 1,250 ரூபாய் UPI கட்டணத் திரையில் உள்ளீர்கள். 4821 இல் முடியும் உங்கள் வங்கிக் கணக்கு தேர்ந்தெடுக்கப்பட்டுள்ளது. கட்டணத்தை முடிக்க கீழே உள்ள நீல Pay 1,250 பொத்தானைத் தட்டி உங்கள் UPI PIN-ஐ உள்ளிடவும்.",
  },
  train: {
    en: "This is your confirmed IRCTC train ticket for Vande Bharat Express 20707 from Secunderabad to Visakhapatnam. Departure is at 5:05 AM from Platform 10, Coach C4, Seat 32 Window. You can tap Show Boarding Pass or Download Ticket at the bottom.",
    te: "ఇది సికింద్రాబాద్ నుండి విశాఖపట్నం వెళ్లే వందే భారత్ ఎక్స్‌ప్రెస్ 20707 కన్ఫర్మ్ అయిన రైలు టికెట్. ఉదయం 5:05 గంటలకు ప్లాట్‌ఫారమ్ 10 నుండి బయలుదేరుతుంది, కోచ్ C4, సీటు 32 విండో సీటు. క్రింద Download Ticket నొక్కి సేవ్ చేసుకోవచ్చు.",
    hi: "यह सिकंदराबाद से विशाखापत्तनम जाने वाली वंदे भारत एक्सप्रेस 20707 का कन्फर्म ट्रेन टिकट है। प्रस्थान सुबह 5:05 बजे प्लेटफॉर्म 10 से है, कोच C4, सीट 32 विंडो। आप नीचे से टिकट डाउनलोड कर सकते हैं।",
    ta: "இது செகந்திராபாத் முதல் விசாகப்பட்டினம் செல்லும் வந்தே பாரத் எக்ஸ்பிரஸ் 20707 உறுதி செய்யப்பட்ட ரயில் டிக்கெட். காலை 5:05 மணிக்கு நடைமேடை 10-இல் இருந்து புறப்படும், பெட்டி C4, இருக்கை 32 ஜன்னல் ஓரம்.",
  },
  settings: {
    en: "You are in Android Display and Accessibility Settings. Display over other apps is currently turned ON for Glimpse, Dark Theme is off, and Font Size is set to Large. Tap Back at the top left to return to your previous app.",
    te: "మీరు Android Display మరియు Accessibility సెట్టింగ్స్‌లో ఉన్నారు. Glimpse కోసం Display over other apps ఆన్‌లో ఉంది, Font Size Large గా సెట్ చేయబడింది. వెనుకకు వెళ్ళడానికి ఎగువ ఎడమవైపు ఉన్న Back నొక్కండి.",
    hi: "आप Android Display और Accessibility सेटिंग्स में हैं। Glimpse के लिए Display over other apps चालू है और फ़ॉन्ट साइज़ Large सेट है। वापस जाने के लिए ऊपर बाईं ओर Back पर टैप करें।",
    ta: "நீங்கள் Android Display மற்றும் Accessibility அமைப்புகளில் உள்ளீர்கள். Glimpse-க்கான Display over other apps இயக்கத்தில் உள்ளது, எழுத்து அளவு Large என அமைக்கப்பட்டுள்ளது.",
  },
  live: {
    en: "I captured your live screen successfully! To get live Gemini Vision analysis of any real app or webpage on your screen, start the server with GEMINI_API_KEY set in your environment. Right now you are viewing the offline demo response.",
    te: "మీ లైవ్ స్క్రీన్ విజయవంతంగా క్యాప్చర్ చేయబడింది! ఏదైనా నిజమైన యాప్ లేదా వెబ్‌పేజీని Gemini AI తో విశ్లేషించడానికి, GEMINI_API_KEY తో సర్వర్‌ను ప్రారంభించండి.",
    hi: "आपकी लाइव स्क्रीन सफलतापूर्वक कैप्चर हो गई है! किसी भी असली ऐप या वेबपेज का लाइव Gemini AI विश्लेषण पाने के लिए, GEMINI_API_KEY के साथ सर्वर शुरू करें।",
    ta: "உங்கள் நேரடித் திரை வெற்றிகரமாகப் படம்பிடிக்கப்பட்டது! எந்தவொரு செயலியையும் Gemini AI மூலம் பகுப்பாய்வு செய்ய, GEMINI_API_KEY உடன் சேவையகத்தைத் தொடங்கவும்.",
  },
};

function sendJson(res, status, payload) {
  const body = JSON.stringify(payload);
  res.writeHead(status, {
    "Content-Type": "application/json; charset=utf-8",
    "Cache-Control": "no-store",
    "X-Content-Type-Options": "nosniff",
  });
  res.end(body);
}

async function readJsonBody(req) {
  const chunks = [];
  let total = 0;
  for await (const chunk of req) {
    total += chunk.length;
    if (total > MAX_BODY_BYTES) {
      throw new Error("PAYLOAD_TOO_LARGE");
    }
    chunks.push(chunk);
  }
  const raw = Buffer.concat(chunks).toString("utf8");
  return JSON.parse(raw);
}

async function callGemini({ imageBase64, mimeType, question, langCode }) {
  const langName = ALLOWED_LANGS.get(langCode) || "English";
  const prompt = question
    ? `You are Glimpse, a helpful screen-reading and navigation assistant.
The user took a screenshot and asked a question in ${langName}.
Rules:
- Answer the question based on what you see in the screenshot.
- Write your ENTIRE answer in ${langName} only.
- Keep it conversational, actionable, and concise — it will be read aloud.
- No markdown, no bullet points, no symbols — plain sentences only.
User's question: "${question}"`
    : `You are Glimpse, a helpful screen-reading and navigation assistant.
The user took a screenshot. Their language is ${langName}.
Rules:
- Describe what you see: the app, key content, and what the user can tap or do next.
- Write your ENTIRE response in ${langName} only.
- Keep it conversational and concise — it will be read aloud.
- No markdown, no bullet points, no symbols — plain sentences only.`;

  const endpoint = `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(GEMINI_MODEL)}:generateContent`;

  const response = await fetch(endpoint, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      "x-goog-api-key": GEMINI_API_KEY,
    },
    body: JSON.stringify({
      contents: [
        {
          parts: [
            { text: prompt },
            { inline_data: { mime_type: mimeType, data: imageBase64 } },
          ],
        },
      ],
      generationConfig: {
        maxOutputTokens: 512,
        temperature: 0.4,
      },
    }),
  });

  const data = await response.json();
  if (!response.ok) {
    const errMsg = data?.error?.message || `HTTP ${response.status}`;
    throw new Error(errMsg);
  }

  const text = data?.candidates?.[0]?.content?.parts?.[0]?.text?.trim();
  if (!text) {
    throw new Error("Empty response from Gemini");
  }
  return text;
}

const server = http.createServer(async (req, res) => {
  try {
    const urlPath = (req.url || "/").split("?")[0];

    if (req.method === "GET" && urlPath === "/api/config") {
      return sendJson(res, 200, {
        mode: GEMINI_API_KEY.length > 0 ? "gemini-live" : "offline-demo",
        model: GEMINI_MODEL,
        languages: Array.from(ALLOWED_LANGS.entries()).map(([code, name]) => ({
          code,
          name,
        })),
      });
    }

    if (req.method === "POST" && urlPath === "/api/analyze") {
      let body;
      try {
        body = await readJsonBody(req);
      } catch (err) {
        if (err.message === "PAYLOAD_TOO_LARGE") {
          return sendJson(res, 413, { success: false, error: "Screenshot too large (max 8 MB)." });
        }
        return sendJson(res, 400, { success: false, error: "Invalid JSON payload." });
      }

      const rawLang = typeof body.language === "string" ? body.language.slice(0, 2).toLowerCase() : "en";
      const langCode = ALLOWED_LANGS.has(rawLang) ? rawLang : "en";
      const question = typeof body.question === "string" ? body.question.trim().slice(0, 400) : "";
      const screenId = typeof body.screenId === "string" && Object.hasOwn(DEMO_RESPONSES, body.screenId)
        ? body.screenId
        : "live";

      const imageDataUrl = typeof body.imageDataUrl === "string" ? body.imageDataUrl : "";
      const match = /^data:(image\/(?:jpeg|png|webp));base64,([A-Za-z0-9+/=]+)$/.exec(imageDataUrl);

      if (GEMINI_API_KEY.length > 0 && match) {
        try {
          const text = await callGemini({
            mimeType: match[1],
            imageBase64: match[2],
            question,
            langCode,
          });
          return sendJson(res, 200, {
            success: true,
            mode: "gemini-live",
            language: langCode,
            response: text,
          });
        } catch (err) {
          return sendJson(res, 502, {
            success: false,
            error: `Gemini API error: ${err.message}`,
          });
        }
      }

      const baseAnswer = DEMO_RESPONSES[screenId][langCode] || DEMO_RESPONSES[screenId].en;
      const responseText = question
        ? `${baseAnswer} (Asked: "${question}")`
        : baseAnswer;

      return sendJson(res, 200, {
        success: true,
        mode: "offline-demo",
        language: langCode,
        response: responseText,
      });
    }

    if (req.method === "GET" && STATIC_FILES.has(urlPath)) {
      const entry = STATIC_FILES.get(urlPath);
      const filePath = path.join(PUBLIC_DIR, entry.file);
      const content = await fs.readFile(filePath);
      res.writeHead(200, {
        "Content-Type": entry.type,
        "X-Content-Type-Options": "nosniff",
      });
      res.end(content);
      return;
    }

    res.writeHead(404, { "Content-Type": "text/plain; charset=utf-8" });
    res.end("Not Found");
  } catch (err) {
    console.error("Server error:", err);
    sendJson(res, 500, { success: false, error: "Internal server error" });
  }
});

server.listen(PORT, "127.0.0.1", () => {
  const modeLabel = GEMINI_API_KEY.length > 0
    ? `Live Gemini (${GEMINI_MODEL})`
    : "Offline Demo Mode (set GEMINI_API_KEY for live Vision AI)";
  console.log(`Glimpse local demo running at http://localhost:${PORT} [${modeLabel}]`);
});
