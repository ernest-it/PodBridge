# PodBridge

AirPods on Android, the way they work on an iPhone: battery for each AirPod and the case, noise control, ear detection, and a battery card when you open the case.

Built for AirPods Pro 2 and AirPods Pro 3 on Samsung and Pixel phones.

> **Status: early.** The app builds and its protocol code is unit tested, but it has not yet been run against real AirPods. Expect rough edges.

## What it does

- **Battery**: left, right and case, with charging state, in the app and in a persistent notification.
- **Battery card**: slides up when the AirPods connect or the case lid opens.
- **Noise control**: Noise Cancellation, Transparency, Adaptive and Off, plus the Adaptive strength slider. Also available as a quick settings tile.
- **Noise Cancellation with one AirPod**.
- **Conversation Awareness**, including lowering media volume while you speak.
- **Ear detection**: pauses when you take an AirPod out and resumes when you put it back.
- **Personalized Volume**, **volume swipe**, and the **Allow Off** setting.
- **Spatial audio**: shows whether the phone offers it for the current output. Spatial audio is rendered by the phone, so the app cannot add it where the phone lacks it.

## What your phone needs

Battery and the battery card read the AirPods' Bluetooth LE broadcast, and work on any phone running Android 12 or later.

Everything else needs a control channel to the AirPods (a classic Bluetooth L2CAP connection). Older Android Bluetooth stacks cannot open it. It is known to work on Pixels running Android 16 QPR3 or later and is expected on Android 17 and later, which for Samsung means One UI 9. On a phone that cannot open it, the app says so and keeps showing battery.

No root and no Shizuku.

## Building

```
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
```

Needs the Android SDK (platform 36) and JDK 17 or later. Android Studio's bundled JDK works.

## Copyright

Copyright © 2026 ernest-it. All rights reserved.

This repository is public so the app and its source can be seen. It carries no license: you may not copy, modify, redistribute or reuse the code without written permission.

AirPods, AirPods Pro and iPhone are trademarks of Apple Inc. This project is not affiliated with or endorsed by Apple.
