<p align="center">
  <img src="branding/icon-512.png" width="128" alt="NexBox lynx mask icon">
</p>

<h1 align="center">NexBox</h1>

<p align="center">Android application virtualization sandbox · <a href="README.md">简体中文</a></p>

## Features

- App cloning
- Group management
- Xposed modules
- Device simulation
- SIM simulation
- Virtual location
- Shared gallery
- App freezing

## Planned

- Google services

## Building & signing

Use JDK 21. Debug and Release share a persistent PKCS12 key whose certificate must match the [public SHA-256 fingerprint](gradle/signing-certificate.sha256). Missing credentials, an invalid key or a fingerprint mismatch fail configuration; there is no Android Debug signing fallback. Private keys and passwords are not included in the source.

For local builds, configure `NEXBOX_KEYSTORE_PATH`, `NEXBOX_KEYSTORE_PASSWORD`, `NEXBOX_KEY_ALIAS` and `NEXBOX_KEY_PASSWORD` through environment variables or the ignored `local.properties`. Environment variables take precedence; relative key paths resolve from the repository root.

GitHub Actions uses repository Secrets: `NEXBOX_KEYSTORE_BASE64` (Base64 of the same PKCS12 file), `NEXBOX_KEYSTORE_PASSWORD`, `NEXBOX_KEY_ALIAS` and `NEXBOX_KEY_PASSWORD`. The workflow remains manual and Release-only, verifying every APK against the fixed certificate fingerprint.

Shared signing does not change Debug/Release debugging capabilities or security boundaries, and does not imply functional verification. Builds signed with the previous key cannot be updated directly. Do not uninstall an existing copy containing important data just to install a new build.

## License & credits

See [LICENSE](LICENSE). For learning, research and lawful personal use only. Do not infringe others' rights.

Thanks to the following projects and contributors for their work and inspiration:

- [Blacks-BlackBox / Black00Z](https://github.com/Black00Z/Blacks-BlackBox), [NewBlackbox / ALEX5402](https://github.com/ALEX5402/NewBlackbox)
- [VirtualApp / asLody](https://github.com/asLody/VirtualApp), [VirtualAPK / didi](https://github.com/didi/VirtualAPK)
- [Dobby / jmpews](https://github.com/jmpews/Dobby), [xDL / hexhacking](https://github.com/hexhacking/xDL)
- [BlackReflection / CodingGay](https://github.com/CodingGay/BlackReflection), [FreeReflection / tiann](https://github.com/tiann/FreeReflection)
- [HookEuicc / Unicorn369](https://github.com/Unicorn369/HookEuicc)
- [Miuix / compose-miuix-ui](https://github.com/compose-miuix-ui/miuix)
- [AndroidLiquidGlass / Kyant0](https://github.com/Kyant0/AndroidLiquidGlass)
