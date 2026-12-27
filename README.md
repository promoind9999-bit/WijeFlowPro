# WijeFlow Pro — Sinhala Wijesekera + WhatsApp One-Touch Quick Reply Keyboard

Ultra-smooth, lightweight, dark/light premium Android keyboard built specifically for **Sinhala Wijesekera** typing and **business-level WhatsApp one-touch quick replies**.

## Highlights
- **Exact 10-10-8 Wijesekera Layout** (Normal, Shift, Long-press Sanyaka hints, English QWERTY, Symbols Page 1 & 2)
- **Native Kombuwa (`ෙ`) Reordering Engine** (`ෙ + ක = කෙ`, `කො`, `කේ`, `කෝ`, `කෞ`, `කෛ`, ZWJ `්‍ර` / `්‍ය` + Smart Backspace)
- **One-Touch WhatsApp Quick Reply Panel** right inside the keyboard toolbar (`⚡` icon)
- **Auto-Send Support:** Detects WhatsApp (`com.whatsapp` / `com.whatsapp.w4b`). Turn on *WhatsApp → Settings → Chats → Enter is send* for true 1-tap send!
- **Clipboard History Panel** (`📋`), **Emoji Bar** (`😊`), **Pin & Usage Sorting**, **Category Filters**, and **JSON Backup / Restore**
- **Theme & Ergonomics:** Obsidian Dark / Clean Light modes, Compact / Standard / Tall key heights, Haptic feedback toggle, Repeatable backspace

## Build APK via Termux + GitHub Actions
```bash
# 1. Unzip in Termux
pkg update && pkg install unzip git -y
unzip WijeFlowPro.zip -d ~/WijeFlowPro
cd ~/WijeFlowPro

# 2. Push to your GitHub repo
git init
git branch -M main
git add .
git commit -m "Initial WijeFlow Pro v1.0"
git remote add origin https://github.com/YOUR_USERNAME/WijeFlowPro.git
git push -u origin main
```
Then open **GitHub → Actions → Build WijeFlow Pro APK** and download `WijeFlow-Pro-v1.0-APK`!

## Fine-Tuning Shift Keys
All keyboard keys live cleanly in one file:
`app/src/main/java/com/wijeflow/pro/keyboard/WijesekeraLayout.kt`
Adjust any Shift or long-press key mapping there and push to rebuild.
