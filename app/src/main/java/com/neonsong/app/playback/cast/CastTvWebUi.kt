package com.neonsong.app.playback.cast

/**
 * Self-contained single-page Apple Music / tvOS Liquid Glass Web TV Receiver served by
 * [CastStreamServer] at `/` and `/tv`.
 *
 * Designed for Smart TV browsers, Android TV, tablets, laptops, and desktop displays on the same
 * Wi-Fi network — providing 60fps mobile-synced progress, word-by-word glow lyrics with
 * 2-singer duet left/right split, crisp lossless/video quality badges, Music Video & Watch Mode
 * video playback, and bidirectional remote controls.
 */
internal object CastTvWebUi {

    fun renderHtml(): String = HTML_DOCUMENT

    private val HTML_DOCUMENT = """<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0, viewport-fit=cover" />
  <meta name="theme-color" content="#07080d" />
  <title>Neon Song TV</title>
  <style>
    :root {
      --bg-a: #16182c;
      --bg-b: #0a1b24;
      --accent: #7c8cff;
      --accent-duet: #f48fb1;
      --glass-bg: rgba(255, 255, 255, 0.08);
      --glass-border: rgba(255, 255, 255, 0.16);
      --text-primary: rgba(255, 255, 255, 0.96);
      --text-muted: rgba(255, 255, 255, 0.62);
      --text-dim: rgba(255, 255, 255, 0.30);
    }
    * { box-sizing: border-box; margin: 0; padding: 0; }
    html, body {
      width: 100%; height: 100%; overflow: hidden;
      background: #06070c; color: var(--text-primary);
      font-family: -apple-system, BlinkMacSystemFont, "SF Pro Display", "Segoe UI", Roboto, sans-serif;
      -webkit-font-smoothing: antialiased;
      user-select: none;
    }
    .backdrop {
      position: fixed; inset: -14%; z-index: 0; pointer-events: none;
      background:
        radial-gradient(circle at 22% 28%, var(--bg-a), transparent 58%),
        radial-gradient(circle at 78% 72%, var(--bg-b), transparent 62%),
        radial-gradient(circle at 50% 10%, rgba(255,255,255,0.06), transparent 45%);
      filter: blur(72px) saturate(1.45);
      transition: background 1.4s ease;
      animation: ambientBreath 18s ease-in-out infinite alternate;
    }
    .backdrop-art {
      position: fixed; inset: -10%; z-index: 0; pointer-events: none;
      background-size: cover; background-position: center;
      opacity: 0.22; filter: blur(95px) saturate(1.6) brightness(0.65);
      transition: opacity 0.9s ease;
    }
    @keyframes ambientBreath {
      0% { transform: scale(1) translate3d(0, 0, 0); }
      100% { transform: scale(1.09) translate3d(-1.5%, 1.5%, 0); }
    }
    .shell {
      position: relative; z-index: 2; width: 100%; height: 100%;
      display: flex; flex-direction: column;
      padding: clamp(14px, 2.5vw, 34px) clamp(18px, 3.6vw, 48px);
      gap: clamp(12px, 2vh, 24px);
    }
    .topbar {
      display: flex; align-items: center; justify-content: space-between;
      gap: 12px; flex-wrap: wrap;
      transition: opacity 0.35s ease, transform 0.35s ease;
    }
    .topbar.quiet { opacity: 0.25; }
    .topbar:hover, .topbar:focus-within { opacity: 1 !important; }
    .pill-row { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
    .glass-pill {
      display: inline-flex; align-items: center; gap: 8px;
      padding: 8px 14px; border-radius: 999px;
      background: var(--glass-bg);
      border: 1px solid var(--glass-border);
      backdrop-filter: blur(22px) saturate(1.5);
      -webkit-backdrop-filter: blur(22px) saturate(1.5);
      font-size: clamp(12px, 1.15vw, 14px); font-weight: 650;
      letter-spacing: 0.02em; color: var(--text-primary);
      cursor: pointer; transition: transform 0.16s ease, background 0.2s ease, border-color 0.2s ease;
    }
    button.glass-pill:hover {
      background: rgba(255, 255, 255, 0.16);
      transform: translateY(-1px);
    }
    button.glass-pill.active {
      background: rgba(124, 140, 255, 0.26);
      border-color: rgba(162, 174, 255, 0.62);
      color: #fff;
    }
    .dot { width: 8px; height: 8px; border-radius: 50%; background: #4ade80; box-shadow: 0 0 10px #4ade80; }
    .dot.buffering { background: #fbbf24; box-shadow: 0 0 10px #fbbf24; animation: pulseDot 1s infinite; }
    .dot.paused { background: #94a3b8; box-shadow: none; }
    @keyframes pulseDot { 0%, 100% { opacity: 1; } 50% { opacity: 0.35; } }
    .quality-pill {
      background: linear-gradient(135deg, rgba(255,255,255,0.14), rgba(255,255,255,0.05));
      border-color: rgba(255,255,255,0.24);
      font-variant-numeric: tabular-nums;
    }
    .stage {
      flex: 1; min-height: 0; position: relative;
      display: grid; grid-template-columns: minmax(280px, 38%) 1fr;
      gap: clamp(22px, 4vw, 60px); align-items: center;
      transition: all 0.45s cubic-bezier(0.22, 1, 0.36, 1);
    }
    .stage.centered {
      grid-template-columns: 1fr; justify-items: center; text-align: center;
    }
    .stage.video-active {
      grid-template-columns: 1fr;
    }
    .deck-col {
      display: flex; flex-direction: column; align-items: flex-start;
      gap: clamp(14px, 2.2vh, 24px); max-width: 520px; width: 100%;
    }
    .stage.centered .deck-col { align-items: center; max-width: 560px; }
    .stage.video-active .deck-col { display: none; }
    .art-wrap {
      position: relative; width: min(100%, 42vh); aspect-ratio: 1 / 1;
      border-radius: 26px; overflow: hidden;
      background: rgba(255, 255, 255, 0.06);
      box-shadow: 0 28px 70px rgba(0,0,0,0.62), 0 0 0 1px rgba(255,255,255,0.16);
      transition: transform 0.6s cubic-bezier(0.22, 1, 0.36, 1);
    }
    .art-wrap.playing { transform: scale(1.018); }
    .art-wrap img { width: 100%; height: 100%; object-fit: cover; display: block; }
    .meta-title {
      font-size: clamp(24px, 3.1vw, 42px); font-weight: 800; line-height: 1.12;
      letter-spacing: -0.025em;
      display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden;
    }
    .meta-sub {
      font-size: clamp(15px, 1.65vw, 22px); font-weight: 600; color: var(--text-muted);
      margin-top: 6px;
      display: -webkit-box; -webkit-line-clamp: 1; -webkit-box-orient: vertical; overflow: hidden;
    }
    .meta-album {
      font-size: clamp(12px, 1.2vw, 15px); color: rgba(255,255,255,0.46);
      margin-top: 4px;
    }
    .progress-box { width: 100%; margin-top: 4px; }
    .bar-track {
      position: relative; width: 100%; height: 7px; border-radius: 999px;
      background: rgba(255,255,255,0.16); cursor: pointer; overflow: hidden;
      transition: height 0.15s ease;
    }
    .bar-track:hover { height: 10px; }
    .bar-fill {
      height: 100%; width: 0%; border-radius: 999px;
      background: linear-gradient(90deg, var(--accent), #fff);
      box-shadow: 0 0 14px rgba(255,255,255,0.45);
      transition: width 0.08s linear;
    }
    .time-row {
      display: flex; justify-content: space-between; margin-top: 8px;
      font-size: 13px; font-weight: 600; color: var(--text-muted);
      font-variant-numeric: tabular-nums;
    }
    .controls-row {
      display: flex; align-items: center; gap: 14px; margin-top: 4px;
    }
    .ctrl-btn {
      width: 46px; height: 46px; border-radius: 50%;
      display: inline-flex; align-items: center; justify-content: center;
      background: rgba(255,255,255,0.10); border: 1px solid rgba(255,255,255,0.18);
      color: #fff; font-size: 18px; cursor: pointer;
      transition: transform 0.14s ease, background 0.18s ease;
    }
    .ctrl-btn:hover { background: rgba(255,255,255,0.22); transform: scale(1.06); }
    .ctrl-btn.primary {
      width: 56px; height: 56px; background: rgba(255,255,255,0.92); color: #0b0d16;
      font-size: 20px; border: none; box-shadow: 0 12px 30px rgba(0,0,0,0.42);
    }
    /* Apple Music Synced Lyrics Pane */
    .lyrics-pane {
      position: relative; height: 100%; width: 100%; overflow-y: auto;
      padding: 22vh 8px 34vh 8px;
      scrollbar-width: none; -ms-overflow-style: none;
      mask-image: linear-gradient(to bottom, transparent 0%, #000 13%, #000 84%, transparent 100%);
      -webkit-mask-image: linear-gradient(to bottom, transparent 0%, #000 13%, #000 84%, transparent 100%);
    }
    .lyrics-pane::-webkit-scrollbar { display: none; }
    .stage.centered .lyrics-pane, .stage.video-active .lyrics-pane { display: none; }
    .lyric-line {
      padding: 12px 16px; margin-bottom: 10px; border-radius: 18px;
      cursor: pointer; text-align: left;
      font-size: clamp(24px, 2.8vw, 40px); font-weight: 800; line-height: 1.24;
      color: var(--text-dim); filter: blur(0.6px);
      transform: scale(0.95); transform-origin: left center;
      transition: color 0.38s ease, filter 0.38s ease, transform 0.42s cubic-bezier(0.22, 1, 0.36, 1), opacity 0.38s ease;
    }
    .lyric-line.duet-right {
      text-align: right; transform-origin: right center;
    }
    .lyric-line.rtl { direction: rtl; text-align: right; transform-origin: right center; }
    .lyric-line.past { color: rgba(255,255,255,0.34); filter: blur(0.4px); }
    .lyric-line.active {
      color: rgba(255,255,255,0.42); filter: blur(0px);
      transform: scale(1);
    }
    .lyric-line.active.plain-sync { color: #ffffff; text-shadow: 0 2px 24px rgba(255,255,255,0.28); }
    .lyric-line.duet-right.active.plain-sync { color: #ffd4e5; text-shadow: 0 2px 24px rgba(244,143,177,0.34); }
    .syl {
      display: inline-block; position: relative;
      --p: 0%;
      background-image: linear-gradient(90deg, #ffffff 0%, #ffffff var(--p), rgba(255,255,255,0.38) var(--p), rgba(255,255,255,0.38) 100%);
      -webkit-background-clip: text; background-clip: text;
      -webkit-text-fill-color: transparent;
      transition: transform 0.2s ease, filter 0.2s ease;
    }
    .lyric-line.duet-right .syl {
      background-image: linear-gradient(90deg, #ffe0ec 0%, #f8bbd0 var(--p), rgba(255,220,235,0.36) var(--p), rgba(255,220,235,0.36) 100%);
    }
    .lyric-line.active .syl.lit { transform: translateY(-1.5px); filter: drop-shadow(0 0 12px rgba(255,255,255,0.38)); }
    .syl.bg { font-size: 0.72em; font-weight: 700; opacity: 0.84; font-style: italic; }
    .translit {
      display: block; margin-top: 6px; font-size: 0.48em; font-weight: 600;
      color: rgba(255,255,255,0.68); -webkit-text-fill-color: initial;
    }
    .wait-dots {
      display: inline-flex; gap: 10px; padding: 14px 16px; margin-bottom: 14px;
    }
    .wait-dots span {
      width: 11px; height: 11px; border-radius: 50%; background: rgba(255,255,255,0.32);
      transition: transform 0.25s ease, background 0.25s ease, box-shadow 0.25s ease;
    }
    .wait-dots span.on {
      background: #fff; transform: scale(1.22); box-shadow: 0 0 14px rgba(255,255,255,0.65);
    }
    /* Video Layer */
    .video-stage {
      display: none; position: relative; width: 100%; height: 100%;
      border-radius: 24px; overflow: hidden;
      background: #000;
      box-shadow: 0 30px 90px rgba(0,0,0,0.72), 0 0 0 1px rgba(255,255,255,0.14);
    }
    .stage.video-active .video-stage { display: block; }
    .video-stage video {
      width: 100%; height: 100%; object-fit: contain; background: #000;
    }
    .video-hud-meta {
      position: absolute; left: 24px; top: 20px; max-width: 56%;
      padding: 10px 16px; border-radius: 16px;
      background: rgba(10,12,20,0.52); border: 1px solid rgba(255,255,255,0.16);
      backdrop-filter: blur(18px);
      transition: opacity 0.35s ease;
    }
    .video-hud-meta.quiet { opacity: 0; pointer-events: none; }
    .video-hud-meta .t { font-size: 18px; font-weight: 800; }
    .video-hud-meta .a { font-size: 13px; color: rgba(255,255,255,0.74); margin-top: 2px; }
    .video-lyrics-overlay {
      position: absolute; left: 50%; bottom: 68px; transform: translateX(-50%);
      width: min(88%, 1020px); text-align: center; pointer-events: none;
      font-size: clamp(22px, 2.6vw, 38px); font-weight: 800; line-height: 1.24;
      text-shadow: 0 4px 18px rgba(0,0,0,0.92), 0 1px 4px rgba(0,0,0,0.85);
      padding: 8px 18px;
    }
    .video-lyrics-overlay.duet-right { text-align: right; }
    .video-lyrics-overlay.duet-left { text-align: left; }
    .video-bottom-bar {
      position: absolute; left: 20px; right: 20px; bottom: 16px;
      display: flex; align-items: center; gap: 14px;
      padding: 10px 16px; border-radius: 18px;
      background: rgba(10,12,20,0.56); border: 1px solid rgba(255,255,255,0.16);
      backdrop-filter: blur(20px);
      transition: opacity 0.35s ease;
    }
    .video-bottom-bar.quiet { opacity: 0; pointer-events: none; }
    .sound-prompt {
      position: fixed; left: 50%; top: 82px; transform: translateX(-50%); z-index: 20;
      display: none; padding: 10px 20px; border-radius: 999px;
      background: rgba(255,255,255,0.94); color: #0a0c14; font-weight: 750;
      font-size: 14px; cursor: pointer; box-shadow: 0 12px 32px rgba(0,0,0,0.45);
    }
    @media (max-width: 860px) {
      .stage { grid-template-columns: 1fr; grid-template-rows: auto 1fr; gap: 14px; }
      .art-wrap { width: 120px; height: 120px; border-radius: 18px; }
      .deck-col { flex-direction: row; align-items: center; flex-wrap: wrap; }
      .lyrics-pane { padding: 12vh 4px 24vh 4px; }
    }
  </style>
</head>
<body>
  <div class="backdrop" id="backdrop"></div>
  <div class="backdrop-art" id="backdropArt"></div>
  <div class="sound-prompt" id="soundPrompt">Tap or press Space to enable TV audio</div>

  <div class="shell">
    <div class="topbar" id="topbar">
      <div class="pill-row">
        <div class="glass-pill"><span class="dot" id="syncDot"></span><span id="syncText">Connecting...</span></div>
        <div class="glass-pill quality-pill" id="qualityPill">Ready</div>
        <div class="glass-pill" id="sourcePill">NEON SONG</div>
      </div>
      <div class="pill-row">
        <button class="glass-pill" id="btnLyrics" type="button">Lyrics</button>
        <button class="glass-pill" id="btnVideo" type="button" style="display:none;">Video</button>
        <button class="glass-pill" id="btnCompanion" type="button">Phone Audio</button>
        <button class="glass-pill" id="btnFullscreen" type="button">Fullscreen</button>
      </div>
    </div>

    <div class="stage centered" id="stage">
      <div class="deck-col">
        <div class="art-wrap" id="artWrap"><img id="artImg" alt="" crossorigin="anonymous" /></div>
        <div style="width:100%; min-width:0;">
          <div class="meta-title" id="titleText">Neon Song TV</div>
          <div class="meta-sub" id="subtitleText">Waiting for playback from your phone...</div>
          <div class="meta-album" id="albumText"></div>
          <div class="progress-box">
            <div class="bar-track" id="seekTrack"><div class="bar-fill" id="seekFill"></div></div>
            <div class="time-row"><span id="posLabel">0:00</span><span id="durLabel">0:00</span></div>
          </div>
          <div class="controls-row">
            <button class="ctrl-btn" id="btnPrev" type="button" title="Previous">&#9198;</button>
            <button class="ctrl-btn primary" id="btnPlay" type="button" title="Play / Pause">&#9654;</button>
            <button class="ctrl-btn" id="btnNext" type="button" title="Next">&#9197;</button>
          </div>
        </div>
      </div>

      <div class="lyrics-pane" id="lyricsPane"></div>

      <div class="video-stage" id="videoStage">
        <video id="tvVideo" playsinline preload="auto"></video>
        <audio id="tvPairedAudio" preload="auto"></audio>
        <div class="video-hud-meta" id="videoMeta">
          <div class="t" id="vTitle"></div>
          <div class="a" id="vSub"></div>
        </div>
        <div class="video-lyrics-overlay" id="videoLyricsOverlay"></div>
        <div class="video-bottom-bar" id="videoBottomBar">
          <button class="ctrl-btn" id="vBtnPrev" type="button">&#9198;</button>
          <button class="ctrl-btn primary" id="vBtnPlay" type="button" style="width:44px;height:44px;">&#9654;</button>
          <button class="ctrl-btn" id="vBtnNext" type="button">&#9197;</button>
          <span id="vPos" style="font-size:13px;font-weight:700;font-variant-numeric:tabular-nums;min-width:44px;">0:00</span>
          <div class="bar-track" id="vSeekTrack" style="flex:1;"><div class="bar-fill" id="vSeekFill"></div></div>
          <span id="vDur" style="font-size:13px;font-weight:700;font-variant-numeric:tabular-nums;min-width:44px;text-align:right;">0:00</span>
        </div>
      </div>
    </div>
  </div>

  <audio id="tvAudioOnly" preload="auto"></audio>

  <script>
    (function () {
      var key = location.hash.slice(1);
      if (!/^[0-9a-f-]{36}$/.test(key)) {
        document.body.textContent = "Open the complete TV link shown in Neon Song on your phone.";
        return;
      }
      var paired = "/paired/" + key;
      var st = null;
      var lyrics = null;
      var lastSyncPerf = performance.now();
      var currentTrackKey = "";
      var currentLyricsVersion = -1;
      var activeLineIdx = -1;
      var lineNodes = [];
      var lastArtUrl = "";
      var lastVideoSrc = "";
      var lastPairedAudioSrc = "";
      var lastAudioOnlySrc = "";
      var quietTimer = null;

      var backdrop = document.getElementById("backdrop");
      var backdropArt = document.getElementById("backdropArt");
      var stage = document.getElementById("stage");
      var topbar = document.getElementById("topbar");
      var syncDot = document.getElementById("syncDot");
      var syncText = document.getElementById("syncText");
      var qualityPill = document.getElementById("qualityPill");
      var sourcePill = document.getElementById("sourcePill");
      var btnLyrics = document.getElementById("btnLyrics");
      var btnVideo = document.getElementById("btnVideo");
      var btnCompanion = document.getElementById("btnCompanion");
      var btnFullscreen = document.getElementById("btnFullscreen");
      var artWrap = document.getElementById("artWrap");
      var artImg = document.getElementById("artImg");
      var titleText = document.getElementById("titleText");
      var subtitleText = document.getElementById("subtitleText");
      var albumText = document.getElementById("albumText");
      var seekTrack = document.getElementById("seekTrack");
      var seekFill = document.getElementById("seekFill");
      var posLabel = document.getElementById("posLabel");
      var durLabel = document.getElementById("durLabel");
      var lyricsPane = document.getElementById("lyricsPane");
      var tvVideo = document.getElementById("tvVideo");
      var tvPairedAudio = document.getElementById("tvPairedAudio");
      var tvAudioOnly = document.getElementById("tvAudioOnly");
      var videoMeta = document.getElementById("videoMeta");
      var vTitle = document.getElementById("vTitle");
      var vSub = document.getElementById("vSub");
      var videoLyricsOverlay = document.getElementById("videoLyricsOverlay");
      var videoBottomBar = document.getElementById("videoBottomBar");
      var vSeekTrack = document.getElementById("vSeekTrack");
      var vSeekFill = document.getElementById("vSeekFill");
      var vPos = document.getElementById("vPos");
      var vDur = document.getElementById("vDur");
      var soundPrompt = document.getElementById("soundPrompt");

      function fmtTime(ms) {
        if (!ms || ms < 0) return "0:00";
        var s = Math.floor(ms / 1000);
        var h = Math.floor(s / 3600);
        var m = Math.floor((s % 3600) / 60);
        var r = s % 60;
        var pad = r < 10 ? "0" + r : "" + r;
        if (h > 0) return h + ":" + (m < 10 ? "0" + m : m) + ":" + pad;
        return m + ":" + pad;
      }

      function sendControl(cmd, extra) {
        var payload = Object.assign({ cmd: cmd }, extra || {});
        fetch(paired + "/api/control", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify(payload)
        }).catch(function () {});
      }

      function wakeHud() {
        topbar.classList.remove("quiet");
        videoMeta.classList.remove("quiet");
        videoBottomBar.classList.remove("quiet");
        clearTimeout(quietTimer);
        quietTimer = setTimeout(function () {
          if (st && st.isPlaying) {
            topbar.classList.add("quiet");
            videoMeta.classList.add("quiet");
            videoBottomBar.classList.add("quiet");
          }
        }, 3500);
      }
      document.addEventListener("mousemove", wakeHud);
      document.addEventListener("touchstart", wakeHud, { passive: true });

      function extractColors(url) {
        if (!url) return;
        var probe = new Image();
        probe.crossOrigin = "anonymous";
        probe.onload = function () {
          try {
            var c = document.createElement("canvas");
            c.width = 16; c.height = 16;
            var ctx = c.getContext("2d");
            ctx.drawImage(probe, 0, 0, 16, 16);
            var data = ctx.getImageData(0, 0, 16, 16).data;
            var r1 = 0, g1 = 0, b1 = 0, n1 = 0;
            var bestSat = -1, br = 124, bg = 140, bb = 255;
            for (var i = 0; i < data.length; i += 4) {
              var r = data[i], g = data[i + 1], b = data[i + 2];
              r1 += r; g1 += g; b1 += b; n1++;
              var mx = Math.max(r, g, b), mn = Math.min(r, g, b);
              var sat = mx > 0 ? (mx - mn) / mx : 0;
              var lum = (r + g + b) / 3;
              if (sat > bestSat && lum > 35 && lum < 225) {
                bestSat = sat; br = r; bg = g; bb = b;
              }
            }
            if (n1 > 0) {
              r1 = Math.round(r1 / n1); g1 = Math.round(g1 / n1); b1 = Math.round(b1 / n1);
              document.documentElement.style.setProperty("--bg-a", "rgb(" + br + "," + bg + "," + bb + ")");
              document.documentElement.style.setProperty("--bg-b", "rgb(" + Math.max(12, Math.round(r1 * 0.55)) + "," + Math.max(14, Math.round(g1 * 0.55)) + "," + Math.max(24, Math.round(b1 * 0.7)) + ")");
              document.documentElement.style.setProperty("--accent", "rgb(" + Math.min(255, br + 40) + "," + Math.min(255, bg + 40) + "," + Math.min(255, bb + 40) + ")");
            }
          } catch (e) {}
        };
        probe.src = url;
      }

      function computeLivePosMs() {
        if (!st) return 0;
        var p = st.positionMs || 0;
        if (st.isPlaying && !st.isBuffering) {
          p += (performance.now() - lastSyncPerf) * (st.speed || 1);
        }
        if (st.durationMs && st.durationMs > 0 && p > st.durationMs) p = st.durationMs;
        return Math.max(0, p);
      }

      function syncMediaElement(el, wantSrc, playing, posSec, speed, muted) {
        if (!el) return;
        if (!wantSrc) {
          if (el.getAttribute("src")) {
            el.pause();
            el.removeAttribute("src");
            el.load();
          }
          return;
        }
        if (el.getAttribute("src") !== wantSrc) {
          el.setAttribute("src", wantSrc);
          el.load();
        }
        el.muted = !!muted;
        try { el.playbackRate = speed || 1; } catch (e) {}
        if (el.readyState >= 1) {
          var diff = Math.abs(el.currentTime - posSec);
          if (diff > 0.65) {
            try { el.currentTime = posSec; } catch (e) {}
          }
        }
        if (playing) {
          if (el.paused) {
            el.play().then(function () {
              soundPrompt.style.display = "none";
            }).catch(function () {
              if (!el.muted) {
                el.muted = true;
                el.play().catch(function () {});
                soundPrompt.style.display = "block";
              }
            });
          }
        } else if (!el.paused) {
          el.pause();
        }
      }

      soundPrompt.onclick = function () {
        soundPrompt.style.display = "none";
        var allowAudio = st && !st.companionMode && !st.chromecastActive;
        if (allowAudio) {
          [tvVideo, tvPairedAudio, tvAudioOnly].forEach(function (el) {
            if (el && el.getAttribute("src")) {
              el.muted = (el === tvVideo && !!(st && st.videoPairedAudioUrl));
              el.play().catch(function () {});
            }
          });
        }
      };

      function buildLyricsDom() {
        lyricsPane.innerHTML = "";
        lineNodes = [];
        activeLineIdx = -1;
        if (!lyrics || lyrics.status === "idle") return;
        if (lyrics.status === "loading") {
          lyricsPane.innerHTML = "<div class='lyric-line active plain-sync'>Loading synced lyrics...</div>";
          return;
        }
        if (lyrics.isInstrumental) {
          lyricsPane.innerHTML = "<div class='lyric-line active plain-sync'>&#9834; Instrumental &#9834;</div>";
          return;
        }
        if (!lyrics.lines || !lyrics.lines.length) {
          if (lyrics.plainLyrics) {
            lyrics.plainLyrics.split(/\r?\n/).forEach(function (txt) {
              var div = document.createElement("div");
              div.className = "lyric-line plain-sync";
              div.textContent = txt;
              lyricsPane.appendChild(div);
            });
          } else {
            lyricsPane.innerHTML = "<div class='lyric-line'>No synced lyrics for this track</div>";
          }
          return;
        }

        lyrics.lines.forEach(function (line, idx) {
          var div = document.createElement("div");
          div.className = "lyric-line";
          if (line.vocalist === 1) div.className += " duet-right";
          if (line.isRtl) div.className += " rtl";
          if (!line.syllables || !line.syllables.length) {
            div.textContent = line.text;
          } else {
            var spanList = [];
            line.syllables.forEach(function (syl, sIdx) {
              if (sIdx > 0 && !syl.append) {
                var prev = line.syllables[sIdx - 1];
                if (prev && !/\s$/.test(prev.text) && !/^\s/.test(syl.text)) {
                  div.appendChild(document.createTextNode(" "));
                }
              }
              var sp = document.createElement("span");
              sp.className = "syl" + (syl.isBackground ? " bg" : "");
              sp.textContent = syl.text;
              div.appendChild(sp);
              spanList.push({ el: sp, t0: syl.timeMs, dur: Math.max(120, syl.durationMs || 380) });
            });
            line._spans = spanList;
          }
          if (line.transliteration) {
            var tr = document.createElement("span");
            tr.className = "translit";
            tr.textContent = line.transliteration;
            div.appendChild(tr);
          }
          div.onclick = function () {
            var t = Math.max(0, line.timeMs - (lyrics.offsetMs || 0));
            sendControl("seek", { positionMs: t });
          };
          lyricsPane.appendChild(div);
          lineNodes.push(div);
        });
      }

      function applyState(nextState) {
        var prevKey = st ? st.trackKey : "";
        st = nextState;
        lastSyncPerf = performance.now();

        titleText.textContent = st.title || "Neon Song TV";
        vTitle.textContent = st.title || "Neon Song TV";
        subtitleText.textContent = st.artist || st.channel || "Connected";
        vSub.textContent = (st.artist || st.channel || "") + (st.qualityBadge ? " • " + st.qualityBadge : "");
        albumText.textContent = st.album || "";

        qualityPill.textContent = st.qualityBadge || "HQ AUDIO";
        sourcePill.textContent = st.mode === "WATCH" ? "WATCH MODE" : (st.isVideoMode && st.hasVideo ? "MUSIC VIDEO" : "NEON MUSIC");

        syncDot.className = "dot" + (st.isBuffering ? " buffering" : (st.isPlaying ? "" : " paused"));
        syncText.textContent = st.isBuffering
          ? "Buffering..."
          : (st.isPlaying ? ("Synced • " + (st.chromecastActive ? st.chromecastName : "Mobile")) : "Paused");

        btnLyrics.classList.toggle("active", !!st.tvLyricsEnabled);
        btnLyrics.style.display = st.mode === "WATCH" ? "none" : "inline-flex";
        btnVideo.style.display = (st.mode === "MUSIC" && st.hasVideo) ? "inline-flex" : "none";
        btnVideo.classList.toggle("active", !!(st.isVideoMode && st.hasVideo));
        btnCompanion.classList.toggle("active", !!st.companionMode);
        btnCompanion.textContent = st.chromecastActive
          ? ("Chromecast: " + st.chromecastName)
          : (st.companionMode ? "Phone Audio + TV Display" : "TV Audio Active");

        var playGlyph = st.isPlaying ? "&#10074;&#10074;" : "&#9654;";
        document.getElementById("btnPlay").innerHTML = playGlyph;
        document.getElementById("vBtnPlay").innerHTML = playGlyph;
        artWrap.classList.toggle("playing", !!st.isPlaying);
        durLabel.textContent = fmtTime(st.durationMs);
        vDur.textContent = fmtTime(st.durationMs);

        if (st.artworkUrl && st.artworkUrl !== lastArtUrl) {
          lastArtUrl = st.artworkUrl;
          artImg.src = st.artworkUrl;
          backdropArt.style.backgroundImage = "url('" + st.artworkUrl + "')";
          extractColors(st.artworkUrl);
        } else if (!st.artworkUrl) {
          lastArtUrl = "";
          artImg.removeAttribute("src");
        }

        var showVideo = !!(st.isVideoMode && st.hasVideo && st.videoUrl);
        var showLyricsPane = !showVideo && st.mode !== "WATCH" && !!st.tvLyricsEnabled;
        stage.classList.toggle("video-active", showVideo);
        stage.classList.toggle("centered", !showVideo && !showLyricsPane);
        videoLyricsOverlay.style.display = (showVideo && st.tvLyricsEnabled) ? "block" : "none";

        // Only play audio on TV web UI when Chromecast is NOT active AND Companion Display Only is OFF.
        var playTvAudio = !st.chromecastActive && !st.companionMode;
        var posSec = (st.positionMs || 0) / 1000;
        var spd = st.speed || 1;
        if (showVideo) {
          syncMediaElement(tvAudioOnly, "", false, 0, spd, true);
          var hasPaired = !!(st.videoPairedAudioUrl);
          syncMediaElement(tvVideo, st.videoUrl, st.isPlaying && !st.isBuffering, posSec, spd, !playTvAudio || hasPaired);
          syncMediaElement(tvPairedAudio, st.videoPairedAudioUrl || "", st.isPlaying && !st.isBuffering, posSec, spd, !playTvAudio);
        } else {
          syncMediaElement(tvVideo, "", false, 0, spd, true);
          syncMediaElement(tvPairedAudio, "", false, 0, spd, true);
          if (playTvAudio && st.audioUrl) {
            syncMediaElement(tvAudioOnly, st.audioUrl, st.isPlaying && !st.isBuffering, posSec, spd, false);
          } else {
            syncMediaElement(tvAudioOnly, "", false, 0, spd, true);
          }
        }

        if (prevKey !== st.trackKey || (st.lyricsVersion && st.lyricsVersion !== currentLyricsVersion)) {
          fetchLyrics();
        }
      }

      function fetchLyrics() {
        fetch(paired + "/api/lyrics").then(function (r) { return r.json(); }).then(function (data) {
          lyrics = data;
          currentLyricsVersion = data.version || 0;
          currentTrackKey = data.trackKey || "";
          buildLyricsDom();
        }).catch(function () {});
      }

      function renderLyricsTick(effPosMs) {
        if (!lyrics || !lyrics.lines || !lyrics.lines.length || !st) {
          videoLyricsOverlay.textContent = "";
          return;
        }
        var lines = lyrics.lines;
        var idx = -1;
        for (var i = 0; i < lines.length; i++) {
          if (lines[i].timeMs <= effPosMs) idx = i;
          else break;
        }

        if (idx !== activeLineIdx) {
          activeLineIdx = idx;
          for (var j = 0; j < lineNodes.length; j++) {
            var nd = lineNodes[j];
            var ln = lines[j];
            var isAct = j === idx;
            var isPast = j < idx;
            var noSyl = !ln.syllables || !ln.syllables.length;
            nd.className = "lyric-line"
              + (ln.vocalist === 1 ? " duet-right" : "")
              + (ln.isRtl ? " rtl" : "")
              + (isAct ? " active" : (isPast ? " past" : ""))
              + (noSyl ? " plain-sync" : "");
          }
          if (idx >= 0 && lineNodes[idx]) {
            lineNodes[idx].scrollIntoView({ behavior: "smooth", block: "center" });
          }
        }

        if (idx >= 0) {
          var activeLn = lines[idx];
          if (activeLn._spans) {
            for (var s = 0; s < activeLn._spans.length; s++) {
              var sp = activeLn._spans[s];
              var frac = (effPosMs - sp.t0) / sp.dur;
              var pct = Math.max(0, Math.min(1, frac)) * 100;
              sp.el.style.setProperty("--p", pct.toFixed(1) + "%");
              sp.el.classList.toggle("lit", frac > 0.02 && frac < 1.15);
            }
          }
          if (st.isVideoMode && st.tvLyricsEnabled) {
            videoLyricsOverlay.className = "video-lyrics-overlay " + (activeLn.vocalist === 1 ? "duet-right" : "duet-left");
            videoLyricsOverlay.textContent = activeLn.text;
          }
        } else {
          videoLyricsOverlay.textContent = "";
        }
      }

      function frameLoop() {
        if (st) {
          var liveMs = computeLivePosMs();
          var pct = st.durationMs > 0 ? Math.min(100, Math.max(0, (liveMs / st.durationMs) * 100)) : 0;
          seekFill.style.width = pct.toFixed(2) + "%";
          vSeekFill.style.width = pct.toFixed(2) + "%";
          var txt = fmtTime(liveMs);
          posLabel.textContent = txt;
          vPos.textContent = txt;

          if (st.tvLyricsEnabled && lyrics && lyrics.isSynced) {
            renderLyricsTick(liveMs + (lyrics.offsetMs || 0));
          }
          if (tvVideo.getAttribute("src") && tvPairedAudio.getAttribute("src") && st.isPlaying && !tvVideo.paused) {
            if (Math.abs(tvPairedAudio.currentTime - tvVideo.currentTime) > 0.08) {
              try { tvPairedAudio.currentTime = tvVideo.currentTime; } catch (e) {}
            }
          }
        }
        requestAnimationFrame(frameLoop);
      }

      function connectEvents() {
        var es = new EventSource(paired + "/events");
        es.addEventListener("state", function (ev) {
          try { applyState(JSON.parse(ev.data)); } catch (e) {}
        });
        es.addEventListener("lyrics", function (ev) {
          try {
            lyrics = JSON.parse(ev.data);
            currentLyricsVersion = lyrics.version || 0;
            buildLyricsDom();
          } catch (e) {}
        });
        es.onerror = function () {
          es.close();
          syncDot.className = "dot paused";
          syncText.textContent = "Reconnecting...";
          setTimeout(connectEvents, 1800);
        };
      }

      function attachSeek(trackEl) {
        trackEl.onclick = function (ev) {
          if (!st || !st.durationMs) return;
          var r = trackEl.getBoundingClientRect();
          var f = Math.max(0, Math.min(1, (ev.clientX - r.left) / r.width));
          sendControl("seek", { positionMs: Math.round(f * st.durationMs) });
        };
      }
      attachSeek(seekTrack);
      attachSeek(vSeekTrack);

      document.getElementById("btnPlay").onclick = function () { sendControl("togglePlayPause"); };
      document.getElementById("vBtnPlay").onclick = function () { sendControl("togglePlayPause"); };
      document.getElementById("btnNext").onclick = function () { sendControl("next"); };
      document.getElementById("vBtnNext").onclick = function () { sendControl("next"); };
      document.getElementById("btnPrev").onclick = function () { sendControl("previous"); };
      document.getElementById("vBtnPrev").onclick = function () { sendControl("previous"); };
      btnLyrics.onclick = function () { sendControl("toggleLyrics"); };
      btnVideo.onclick = function () { sendControl("toggleVideo"); };
      btnCompanion.onclick = function () {
        if (st && !st.chromecastActive) sendControl("toggleCompanion");
      };
      btnFullscreen.onclick = function () {
        if (!document.fullscreenElement) {
          document.documentElement.requestFullscreen && document.documentElement.requestFullscreen().catch(function () {});
        } else {
          document.exitFullscreen && document.exitFullscreen().catch(function () {});
        }
      };

      document.addEventListener("keydown", function (ev) {
        wakeHud();
        var k = ev.key;
        if (k === " " || k === "k" || k === "K") { ev.preventDefault(); sendControl("togglePlayPause"); }
        else if (k === "ArrowRight") { ev.preventDefault(); sendControl("seek", { positionMs: Math.max(0, computeLivePosMs() + 10000) }); }
        else if (k === "ArrowLeft") { ev.preventDefault(); sendControl("seek", { positionMs: Math.max(0, computeLivePosMs() - 10000) }); }
        else if (k === "n" || k === "N") { sendControl("next"); }
        else if (k === "p" || k === "P") { sendControl("previous"); }
        else if (k === "l" || k === "L" || k === "c" || k === "C") { sendControl("toggleLyrics"); }
        else if (k === "v" || k === "V") { sendControl("toggleVideo"); }
        else if (k === "f" || k === "F") { btnFullscreen.click(); }
      });

      fetch(paired + "/api/state").then(function (r) { return r.json(); }).then(applyState).catch(function () {});
      fetchLyrics();
      connectEvents();
      requestAnimationFrame(frameLoop);
    })();
  </script>
</body>
</html>
"""
}
