# FreeAim Master (Android)

A **100% free, ad-free, open-source** 8-Ball Pool aiming & bank-shot trainer for Android, featuring a **Standalone Interactive Practice Table** and a **Floating Guideline Overlay with Real-Time Screen Auto-Detection**.

## Features (All Unlocked)
- **Live Screen Auto-Detect (`MediaProjection`)**: Reads visible screen pixels without modifying or patching any game APK — automatically detects the pool table felt bounds, cue ball, up to 15 object balls, and active white aiming line on real pool games.
- **Auto-Extending Guideline**: Full-table raycasting with ghost-ball contact preview and glowing green target-pocket / red scratch rings.
- **3-Line Guideline**: Primary cue path + Object-ball target path + Cue-ball post-impact deflection path.
- **Bank Shots & Kick Shots**: Multi-bounce cushion reflection geometry (0–4 bounces).
- **Standalone Practice Table**: Real-time 2D elastic ball & cushion physics, 6-pocket table, 0.5° fine-tuning buttons, power slider, Bank Drill preset, and 3 felt themes.
- **Manual Overlay Mode**: Draggable `CUE`, `OBJ`, and `AIM` handles + calibratable table bounds + **Lock (Pass)** touch pass-through mode.

## How to Use Over a Real Pool Game
1. Open **FreeAim Master** and toggle **Floating Guideline Overlay** ON (grant "Display over other apps").
2. Open your pool game, expand the red **`Aim`** floating pill, and tap **`Auto: OFF`** → approve screen capture (`Entire screen` or the pool app).
3. Aim your cue in the game — the cyan/blue/gold 3-line & bank-shot guidelines track automatically!
4. *(Optional)* If a custom patterned table isn't framed tightly, tap **`Frame: OFF`** → drag the two green corners to fit the cushions → tap **`Frame: ON`** to lock your custom table bounds while keeping Auto-Detect active.

## How to Build the APK (GitHub Actions)
1. Push the repository to GitHub.
2. Open the **Actions** tab → click the latest green **Build Android APK** run.
3. Download **`FreeAimMaster-debug-apk`** from **Artifacts** and install `app-debug.apk` on Android 8.0+ (API 26+).
