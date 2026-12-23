(() => {
  "use strict";

  const modeBadge = document.getElementById("mode-badge");
  const stateBadge = document.getElementById("state-badge");
  const btnModeSim = document.getElementById("btn-mode-sim");
  const btnModeLive = document.getElementById("btn-mode-live");
  const simScreenPicker = document.getElementById("sim-screen-picker");
  const screenSelect = document.getElementById("screen-select");
  const langSelect = document.getElementById("lang-select");
  const questionInput = document.getElementById("question-input");
  const toggleMic = document.getElementById("toggle-mic");
  const toggleTts = document.getElementById("toggle-tts");
  const pipelineSteps = document.getElementById("pipeline-steps");
  const captureCanvas = document.getElementById("capture-canvas");
  const captureThumb = document.getElementById("capture-thumb");
  const captureEmpty = document.getElementById("capture-empty");
  const captureMeta = document.getElementById("capture-meta");

  const phoneScreen = document.getElementById("phone-screen");
  const simViewport = document.getElementById("sim-viewport");
  const liveVideo = document.getElementById("live-video");
  const captureFlash = document.getElementById("capture-flash");
  const fab = document.getElementById("floating-fab");
  const resultOverlay = document.getElementById("result-overlay");
  const overlayBody = document.getElementById("overlay-body");
  const btnCopy = document.getElementById("btn-copy");
  const btnClose = document.getElementById("btn-close");

  let captureMode = "sim"; // "sim" | "live"
  let currentState = "IDLE";
  let mediaStream = null;

  const LANG_TAGS = {
    en: "en-US",
    te: "te-IN",
    hi: "hi-IN",
    ta: "ta-IN",
  };

  // ── Simulated Android Screens (built with safe DOM APIs) ──────────────────

  const SIM_SCREENS = {
    upi: {
      title: "UPI Pay",
      pill: "Verified",
      heroLabel: "Paying FreshMart Groceries",
      heroValue: "₹ 1,250.00",
      rows: [
        ["UPI ID", "freshmart@okaxis"],
        ["From Account", "HDFC Bank •••• 4821"],
        ["Note", "Weekly groceries"],
        ["Status", "Ready for UPI PIN"],
      ],
      cta: "Pay ₹1,250",
    },
    train: {
      title: "IRCTC Rail Connect",
      pill: "CNF · Confirmed",
      heroLabel: "20707 Vande Bharat Exp",
      heroValue: "SC → VSKP",
      rows: [
        ["Departure", "05:05 AM · Platform 10"],
        ["Coach / Seat", "Coach C4 · Seat 32 (Window)"],
        ["PNR", "4521893047"],
        ["Passenger", "Rakesh K · Confirmed"],
      ],
      cta: "Download Ticket",
    },
    settings: {
      title: "Display & Accessibility",
      pill: "Android 15",
      heroLabel: "Overlay Permissions",
      heroValue: "Glimpse: ON",
      rows: [
        ["Display over other apps", "Allowed"],
        ["MediaProjection FGS", "Active"],
        ["Font Size", "Large (115%)"],
        ["Dark Theme", "Off"],
      ],
      cta: "Back to Previous App",
    },
  };

  function renderSimulatedScreen(id) {
    const data = SIM_SCREENS[id] || SIM_SCREENS.upi;
    simViewport.replaceChildren();

    const header = document.createElement("div");
    header.className = "sim-header";
    const hTitle = document.createElement("span");
    hTitle.textContent = data.title;
    const pill = document.createElement("span");
    pill.className = "sim-pill";
    pill.textContent = data.pill;
    header.append(hTitle, pill);

    const heroCard = document.createElement("div");
    heroCard.className = "sim-card";
    const label = document.createElement("div");
    label.style.fontSize = "12px";
    label.style.color = "#64748b";
    label.textContent = data.heroLabel;
    const amount = document.createElement("div");
    amount.className = "sim-amount";
    amount.textContent = data.heroValue;
    heroCard.append(label, amount);

    const detailsCard = document.createElement("div");
    detailsCard.className = "sim-card";
    for (const [k, v] of data.rows) {
      const row = document.createElement("div");
      row.className = "sim-row";
      const rk = document.createElement("span");
      rk.style.color = "#64748b";
      rk.textContent = k;
      const rv = document.createElement("strong");
      rv.textContent = v;
      row.append(rk, rv);
      detailsCard.appendChild(row);
    }

    const cta = document.createElement("button");
    cta.type = "button";
    cta.className = "sim-cta";
    cta.textContent = data.cta;

    simViewport.append(header, heroCard, detailsCard, cta);
  }

  // Render simulated screen onto a Canvas Bitmap (mirrors ImageReader -> Bitmap)
  function renderSimToDataUrl(id) {
    const data = SIM_SCREENS[id] || SIM_SCREENS.upi;
    const ctx = captureCanvas.getContext("2d");
    const w = captureCanvas.width;
    const h = captureCanvas.height;

    ctx.fillStyle = "#f8fafc";
    ctx.fillRect(0, 0, w, h);

    ctx.fillStyle = "#1e293b";
    ctx.font = "bold 20px sans-serif";
    ctx.fillText(data.title, 20, 40);

    ctx.fillStyle = "#ffffff";
    ctx.fillRect(16, 60, w - 32, 92);
    ctx.strokeStyle = "#cbd5e1";
    ctx.strokeRect(16, 60, w - 32, 92);

    ctx.fillStyle = "#64748b";
    ctx.font = "13px sans-serif";
    ctx.fillText(data.heroLabel, 28, 86);

    ctx.fillStyle = "#0f172a";
    ctx.font = "bold 28px sans-serif";
    ctx.fillText(data.heroValue, 28, 128);

    ctx.fillStyle = "#ffffff";
    ctx.fillRect(16, 170, w - 32, 180);
    ctx.strokeRect(16, 170, w - 32, 180);

    let y = 205;
    for (const [k, v] of data.rows) {
      ctx.fillStyle = "#64748b";
      ctx.font = "12px sans-serif";
      ctx.fillText(k, 28, y);
      ctx.fillStyle = "#0f172a";
      ctx.font = "bold 12px sans-serif";
      ctx.fillText(v, 145, y);
      y += 38;
    }

    ctx.fillStyle = "#2563eb";
    ctx.fillRect(16, 374, w - 32, 46);
    ctx.fillStyle = "#ffffff";
    ctx.font = "bold 15px sans-serif";
    ctx.fillText(data.cta, 96, 402);

    return captureCanvas.toDataURL("image/jpeg", 0.85);
  }

  function captureLiveFrameToDataUrl() {
    const vw = liveVideo.videoWidth || 640;
    const vh = liveVideo.videoHeight || 360;
    const maxDim = 960;
    const scale = Math.min(1, maxDim / Math.max(vw, vh));
    captureCanvas.width = Math.round(vw * scale);
    captureCanvas.height = Math.round(vh * scale);
    const ctx = captureCanvas.getContext("2d");
    ctx.drawImage(liveVideo, 0, 0, captureCanvas.width, captureCanvas.height);
    return captureCanvas.toDataURL("image/jpeg", 0.85);
  }

  // ── State Machine Helpers ─────────────────────────────────────────────────

  function setState(next) {
    currentState = next;
    stateBadge.textContent = `STATE: ${next}`;
    stateBadge.className = next === "IDLE" ? "badge badge-idle" : "badge badge-busy";
    for (const li of pipelineSteps.querySelectorAll("li")) {
      li.classList.toggle("active", li.dataset.step === next);
    }
  }

  function showOverlay(text, allowCopy) {
    resultOverlay.hidden = false;
    overlayBody.textContent = text;
    btnCopy.hidden = !allowCopy;
  }

  function hideOverlay() {
    if ("speechSynthesis" in window) {
      window.speechSynthesis.cancel();
    }
    resultOverlay.hidden = true;
    setState("IDLE");
  }

  function delay(ms) {
    return new Promise((resolve) => setTimeout(resolve, ms));
  }

  // ── Voice Input (Web Speech API) ──────────────────────────────────────────

  function listenWithMic(langCode) {
    return new Promise((resolve) => {
      const SpeechRec = window.SpeechRecognition || window.webkitSpeechRecognition;
      if (!SpeechRec) {
        resolve("");
        return;
      }

      const rec = new SpeechRec();
      rec.lang = LANG_TAGS[langCode] || "en-US";
      rec.interimResults = false;
      rec.maxAlternatives = 1;

      let settled = false;
      let left = 3;
      showOverlay(`🎤 Listening… ${left}\nSpeak your question (silence = auto-describe)`, false);

      const timer = setInterval(() => {
        left -= 1;
        if (left > 0 && !settled) {
          showOverlay(`🎤 Listening… ${left}\nSpeak your question (silence = auto-describe)`, false);
        } else if (!settled) {
          clearInterval(timer);
          try { rec.stop(); } catch (_) { /* ignore */ }
        }
      }, 1000);

      rec.onresult = (event) => {
        if (settled) return;
        settled = true;
        clearInterval(timer);
        const transcript = event.results?.[0]?.[0]?.transcript || "";
        resolve(transcript.trim());
      };

      rec.onerror = () => {
        if (settled) return;
        settled = true;
        clearInterval(timer);
        resolve("");
      };

      rec.onend = () => {
        if (settled) return;
        settled = true;
        clearInterval(timer);
        resolve("");
      };

      try {
        rec.start();
      } catch (_) {
        clearInterval(timer);
        resolve("");
      }
    });
  }

  // ── TTS Read-Aloud ────────────────────────────────────────────────────────

  function speakText(text, langCode) {
    return new Promise((resolve) => {
      if (!toggleTts.checked || !("speechSynthesis" in window)) {
        resolve();
        return;
      }
      window.speechSynthesis.cancel();
      const utter = new SpeechSynthesisUtterance(text);
      utter.lang = LANG_TAGS[langCode] || "en-US";
      utter.onend = () => resolve();
      utter.onerror = () => resolve();
      window.speechSynthesis.speak(utter);
    });
  }

  // ── Full Glimpse Capture Pipeline ─────────────────────────────────────────

  async function runGlimpsePipeline() {
    if (currentState !== "IDLE") return;

    // 1. CAPTURING
    setState("CAPTURING");
    fab.classList.add("hidden-for-capture");
    resultOverlay.hidden = true;
    await delay(180);

    captureFlash.classList.add("flash");
    setTimeout(() => captureFlash.classList.remove("flash"), 160);

    let dataUrl;
    let screenId = screenSelect.value;
    if (captureMode === "live") {
      if (!mediaStream) {
        fab.classList.remove("hidden-for-capture");
        setState("IDLE");
        showOverlay("⚠️ Live screen capture is not active. Click 'Live Screen Capture' first.", false);
        return;
      }
      screenId = "live";
      dataUrl = captureLiveFrameToDataUrl();
    } else {
      dataUrl = renderSimToDataUrl(screenId);
    }

    captureThumb.src = dataUrl;
    captureThumb.hidden = false;
    captureEmpty.hidden = true;
    captureMeta.textContent = `${captureCanvas.width}×${captureCanvas.height} JPEG`;

    await delay(180);
    fab.classList.remove("hidden-for-capture");

    // 2. LISTENING
    setState("LISTENING");
    const langCode = langSelect.value;
    let question = questionInput.value.trim();

    if (toggleMic.checked && !question) {
      question = await listenWithMic(langCode);
    } else {
      showOverlay(
        question
          ? `🎤 Captured question: "${question}"`
          : "🎤 Listening… (auto-describe mode)",
        false
      );
      await delay(650);
    }

    // 3. ANALYSING
    setState("ANALYSING");
    showOverlay(
      question ? `🤖 Thinking… "${question}"` : "🤖 Analysing screenshot…",
      false
    );

    try {
      const resp = await fetch("/api/analyze", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          imageDataUrl: dataUrl,
          question,
          language: langCode,
          screenId,
        }),
      });
      const result = await resp.json();

      if (!result.success) {
        setState("IDLE");
        showOverlay(`❌ ${result.error || "Analysis failed"}`, false);
        return;
      }

      // 4. SPEAKING
      setState("SPEAKING");
      showOverlay(result.response, true);
      await speakText(result.response, result.language || langCode);
      if (currentState === "SPEAKING") {
        setState("IDLE");
      }
    } catch (err) {
      setState("IDLE");
      showOverlay(`❌ Network error: ${err.message}`, false);
    }
  }

  // ── Draggable FAB (matches WindowManager touch drag vs tap logic) ─────────

  let isPointerDown = false;
  let wasDragged = false;
  let startX = 0;
  let startY = 0;
  let fabStartLeft = 0;
  let fabStartTop = 0;

  fab.addEventListener("pointerdown", (e) => {
    isPointerDown = true;
    wasDragged = false;
    try { fab.setPointerCapture(e.pointerId); } catch (_) { /* synthetic event */ }
    startX = e.clientX;
    startY = e.clientY;
    fabStartLeft = fab.offsetLeft;
    fabStartTop = fab.offsetTop;
  });

  fab.addEventListener("pointermove", (e) => {
    if (!isPointerDown) return;
    const dx = e.clientX - startX;
    const dy = e.clientY - startY;
    if (dx * dx + dy * dy >= 64) {
      wasDragged = true;
    }
    const maxLeft = phoneScreen.clientWidth - fab.offsetWidth - 8;
    const maxTop = phoneScreen.clientHeight - fab.offsetHeight - 8;
    const nextLeft = Math.max(8, Math.min(maxLeft, fabStartLeft + dx));
    const nextTop = Math.max(8, Math.min(maxTop, fabStartTop + dy));
    fab.style.left = `${nextLeft}px`;
    fab.style.top = `${nextTop}px`;
  });

  fab.addEventListener("pointerup", () => {
    isPointerDown = false;
  });

  fab.addEventListener("click", () => {
    if (wasDragged) {
      wasDragged = false;
      return;
    }
    runGlimpsePipeline();
  });

  // ── Mode Switching ────────────────────────────────────────────────────────

  function stopLiveStream() {
    if (mediaStream) {
      for (const track of mediaStream.getTracks()) {
        track.stop();
      }
      mediaStream = null;
    }
    liveVideo.srcObject = null;
  }

  btnModeSim.addEventListener("click", () => {
    stopLiveStream();
    captureMode = "sim";
    btnModeSim.className = "btn btn-primary active";
    btnModeLive.className = "btn btn-outline";
    simScreenPicker.hidden = false;
    simViewport.hidden = false;
    liveVideo.hidden = true;
    renderSimulatedScreen(screenSelect.value);
  });

  btnModeLive.addEventListener("click", async () => {
    if (!navigator.mediaDevices || !navigator.mediaDevices.getDisplayMedia) {
      showOverlay("❌ Your browser does not support getDisplayMedia screen capture.", false);
      return;
    }
    try {
      stopLiveStream();
      mediaStream = await navigator.mediaDevices.getDisplayMedia({
        video: { cursor: "never" },
        audio: false,
      });
      liveVideo.srcObject = mediaStream;
      captureMode = "live";
      btnModeLive.className = "btn btn-primary active";
      btnModeSim.className = "btn btn-outline";
      simScreenPicker.hidden = true;
      simViewport.hidden = true;
      liveVideo.hidden = false;

      const [videoTrack] = mediaStream.getVideoTracks();
      if (videoTrack) {
        videoTrack.onended = () => btnModeSim.click();
      }
    } catch (_) {
      showOverlay("⚠️ Screen sharing permission was cancelled.", false);
    }
  });

  screenSelect.addEventListener("change", () => renderSimulatedScreen(screenSelect.value));
  btnClose.addEventListener("click", hideOverlay);
  btnCopy.addEventListener("click", async () => {
    try {
      await navigator.clipboard.writeText(overlayBody.textContent || "");
      btnCopy.textContent = "✅";
      setTimeout(() => { btnCopy.textContent = "📋"; }, 1200);
    } catch (_) { /* ignore */ }
  });

  // ── Init ──────────────────────────────────────────────────────────────────

  renderSimulatedScreen(screenSelect.value);

  fetch("/api/config")
    .then((r) => r.json())
    .then((cfg) => {
      modeBadge.textContent = cfg.mode === "gemini-live"
        ? `Live Gemini (${cfg.model})`
        : "Offline Demo Mode";
    })
    .catch(() => {
      modeBadge.textContent = "Server Offline";
    });
})();
