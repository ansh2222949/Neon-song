# Neon Song Custom Google Cast Web Receiver

Google Chromecast runs an HTML5 Web Receiver application for the active Receiver App ID (`BuildConfig.CAST_RECEIVER_ID`).

## Default behavior (Zero Setup Required)
- Without `NEONSONG_CAST_RECEIVER_ID`, Neon Song uses Google's **Default Media Receiver (`CC1AD845`)** with:
  - Hi-Res Audio & Muxed/HLS Video (Music Video + Watch Mode)
  - Quality metadata + upgraded high-res album art
  - Synced WebVTT caption tracks (`/lyrics/{token}.vtt`) toggleable via **TV Lyrics**
- AND Neon Song's built-in **TV Web Display** (`http://<phone-ip>:<port>/tv`) renders the full **Apple Music / tvOS Liquid Glass** UI immediately on any Smart TV, Android TV, or laptop browser with zero registration.

## Enabling the Custom UI natively on Chromecast hardware
1. Host [`index.html`](index.html) over HTTPS (e.g., GitHub Pages / Cloudflare Pages).
2. Register the HTTPS URL as a Custom Receiver in the Google Cast SDK Developer Console (`cast.google.com/publish`).
3. Put the assigned App ID in `gradle.properties` or `-PNEONSONG_CAST_RECEIVER_ID=YOUR_APP_ID`:
   ```properties
   NEONSONG_CAST_RECEIVER_ID=YOUR_APP_ID
   ```
Neon Song automatically sends track metadata, quality badges, and full word-synced duet lyrics over `urn:x-cast:com.neonsong.app`.
