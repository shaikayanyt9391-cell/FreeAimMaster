# FreeAim Master (Android)

A **100% free, ad-free, open-source** 8-Ball Pool aiming & bank-shot trainer for Android, featuring both a **Standalone Interactive Practice Table** and a **Floating Guideline Overlay**.

## Features (All Unlocked)
- **Auto-Extending Guideline**: Full-table raycasting with ghost-ball contact preview.
- **3-Line Guideline**: Primary cue path + Object ball target path + 90° cue-ball deflection tangent line.
- **Bank Shots & Kick Shots**: Multi-bounce cushion reflection geometry (0–3 bounces).
- **Standalone Practice Table**: Real-time 2D elastic ball & cushion physics, 6-pocket table, 0.5° fine-tuning buttons, power slider, Bank Drill preset, and 3 felt themes (Crimson, Green, Blue).
- **Floating Overlay Mode**: Draggable `CUE`, `OBJ`, and `AIM` handles + calibratable table bounds + **Lock (Pass-through)** mode so touches pass through to the screen underneath.

## How to Build the APK (No Local Android Studio Needed)
1. Push the `FreeAimMaster` folder to a GitHub repository.
2. Open the **Actions** tab on GitHub — the included workflow (`.github/workflows/build-apk.yml`) automatically runs unit tests and builds `app-debug.apk`.
3. Download the **`FreeAimMaster-debug-apk`** artifact and install it on your Android phone (Android 8.0+ / API 26+).

Or open `FreeAimMaster` directly in **Android Studio** and click **Run** / **Build APK(s)**.
