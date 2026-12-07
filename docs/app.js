(() => {
  const waveBox = document.getElementById("waveBox");
  const micBtn = document.getElementById("micBtn");
  const timerEl = document.getElementById("phoneTimer");
  const hintEl = document.getElementById("micHint");
  const resultTitle = document.getElementById("demoTitle");
  const resultMeta = document.getElementById("demoMeta");
  const modeStatus = document.getElementById("modeStatus");
  const toggleOnline = document.getElementById("toggleOnline");
  const toggleOffline = document.getElementById("toggleOffline");

  if (!waveBox || !micBtn) return;

  const BAR_COUNT = 28;
  const bars = [];
  for (let i = 0; i < BAR_COUNT; i++) {
    const bar = document.createElement("div");
    bar.className = "wave-bar";
    bar.style.height = `${12 + Math.round(Math.sin(i * 0.5) * 6)}%`;
    waveBox.appendChild(bar);
    bars.push(bar);
  }

  const samples = [
    {
      title: "Call dentist Friday at 15:00",
      meta: "Nudge Fri 15:00 • Voice & text reset Sat 04:00 → 30-day Bin"
    },
    {
      title: "Pick up fresh sourdough bread",
      meta: "No date spoken • 1-day note resets at 04:00 → 30-day Bin"
    },
    {
      title: "Send invoice tomorrow at 09:00",
      meta: "Nudge Tomorrow 09:00 • Synced via DAVx5 • Resets next 04:00"
    }
  ];

  let sampleIdx = 0;
  let recording = false;
  let offline = false;
  let waveTimer = null;
  let startTs = 0;

  function setOfflineMode(nextOffline) {
    offline = nextOffline;
    if (modeStatus) {
      modeStatus.textContent = offline ? "Offline" : "Online";
    }
    if (toggleOnline && toggleOffline) {
      toggleOnline.classList.toggle("active", !offline);
      toggleOnline.setAttribute("aria-pressed", String(!offline));
      toggleOffline.classList.toggle("active", offline);
      toggleOffline.setAttribute("aria-pressed", String(offline));
    }
    const activeSample = samples[(sampleIdx + samples.length - 1) % samples.length];
    const engineTag = offline ? "Offline Vosk (0 bytes)" : "Groq Whisper v3 Turbo";
    if (!recording && resultMeta && activeSample) {
      resultMeta.textContent = `${engineTag} • ${activeSample.meta}`;
    }
  }

  if (toggleOnline) {
    toggleOnline.addEventListener("click", () => setOfflineMode(false));
  }
  if (toggleOffline) {
    toggleOffline.addEventListener("click", () => setOfflineMode(true));
  }

  function startDemo() {
    recording = true;
    startTs = Date.now();
    micBtn.classList.add("recording");
    timerEl.classList.add("active");
    hintEl.textContent = "Listening... click again to simulate Vol+ & Vol− stop";

    waveTimer = window.setInterval(() => {
      const elapsedSec = Math.floor((Date.now() - startTs) / 1000);
      const mm = String(Math.floor(elapsedSec / 60)).padStart(2, "0");
      const ss = String(elapsedSec % 60).padStart(2, "0");
      timerEl.textContent = `${mm}:${ss}`;

      bars.forEach((bar, i) => {
        const taper = 1 - Math.abs(i / (BAR_COUNT - 1) - 0.5) * 0.55;
        const level = (22 + Math.random() * 72) * taper;
        bar.style.height = `${Math.max(10, Math.round(level))}%`;
      });
    }, 90);
  }

  function stopDemo() {
    recording = false;
    window.clearInterval(waveTimer);
    micBtn.classList.remove("recording");
    timerEl.classList.remove("active");
    timerEl.textContent = "00:00";
    hintEl.textContent = "Click to simulate physical Vol+ & Vol− start / stop";

    bars.forEach((bar, i) => {
      bar.style.height = `${12 + Math.round(Math.sin(i * 0.5) * 6)}%`;
    });

    const picked = samples[sampleIdx % samples.length];
    sampleIdx++;
    const engineTag = offline ? "Offline Vosk (0 bytes)" : "Groq Whisper v3 Turbo";
    resultTitle.textContent = picked.title;
    resultMeta.textContent = `${engineTag} • ${picked.meta}`;
  }

  micBtn.addEventListener("click", () => {
    if (recording) stopDemo();
    else startDemo();
  });
})();
