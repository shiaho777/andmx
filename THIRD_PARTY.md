# Third-party components

This inventory records what is known about the signed AndMX release source and binary. Rights clearance and outstanding asset checks are tracked in the [preview release runbook](docs/preview-release.md).

| Component | Use in AndMX | Terms and source |
| --- | --- | --- |
| Tomlj 1.1.1 | TOML parsing for MCP imports | [Apache-2.0](LICENSE) · [Source](https://github.com/tomlj/tomlj) |
| ANTLR 4.11.1 runtime | TOML parser runtime | [BSD-3-Clause](licenses/ANTLR-4.txt) · [Source](https://github.com/antlr/antlr4/tree/4.11.1) |
| Checker Framework qualifiers | Type annotations for Tomlj | [MIT](licenses/Checker-Qual.txt) · [Source](https://github.com/typetools/checker-framework/tree/checker-framework-3.21.2/checker-qual) |
| JSch 2.28.9 | In-app SSH transport and PTY channels | [BSD-style license and included notices](licenses/JSch.txt) · [Source](https://github.com/mwiede/jsch) |
| Bouncy Castle bcprov-jdk18on 1.86 | SSH algorithm support on Android | [MIT license](licenses/Bouncy-Castle.md) · [Source](https://github.com/bcgit/bc-java) |
| MiSans Variable | Bundled UI and reading font (MiSansVF.ttf), SHA-256 `0ddef90648998900175cfdca9a6f087a2544c182f130b0ad4f7e94a03a115e79` | [Xiaomi MiSans and font license](https://hyperos.mi.com/font/download) · [Original archive](https://hyperos.mi.com/font-download/MiSans.zip) |
| TypeScript 5.9.3 | Offline type checking and script compilation in the AndMX workflow analyzer. | [Apache-2.0](licenses/TypeScript.txt) · [Third-party notices](licenses/TypeScript-notices.txt) · [Source](https://github.com/microsoft/TypeScript/tree/v5.9.3) |
| ZCode | Historical sources for model capability data (v3.17.2), workflow test fixtures, Android development plugin adaptations and [design reference](https://github.com/zai-org/ZCode/blob/fec975905a2abd4c07e35c40d51fa097a2258ec9/DESIGN.md). | Apache-2.0 at both [v3.17.2](https://github.com/zai-org/ZCode/blob/v3.17.2/LICENSE) and [v3.18.2](https://github.com/zai-org/ZCode/blob/v3.18.2/LICENSE). [License text](licenses/Apache-2.0.txt) |
| whisper.cpp and ggml | Native on-device speech processing. The model is obtained on demand. | MIT. [Vendored license](app/src/main/cpp/whisper.cpp/LICENSE) · [Source revision and file scope](app/src/main/cpp/whisper.cpp/ANDMX_SOURCE.txt) |
| KaTeX 0.16.11 | Offline formula rendering and associated fonts. | MIT. [License text](licenses/KaTeX-MIT.txt) · [Upstream release](https://github.com/KaTeX/KaTeX/tree/v0.16.11) |
| Mermaid | Offline diagrams. The precise revision of the bundled minified file is pending confirmation. | MIT upstream. [License text](licenses/Mermaid-MIT.txt) · [Upstream repository](https://github.com/mermaid-js/mermaid) |
| Mochi Compose 0.8.5 | Material controls, theme integration, shapes, motion and charts (mochi-compose, mochi-m3, mochi-material3). | [Apache-2.0](licenses/Apache-2.0.txt) · [Source](https://github.com/feice11/mochi-compose/tree/v0.8.5) |
| AndroidX, Jetpack Compose, Material Components, Hilt and Dagger | Android UI, navigation, persistence and dependency injection. | Apache-2.0. [AndroidX](https://github.com/androidx/androidx/blob/androidx-main/LICENSE.txt) · [Dagger](https://github.com/google/dagger/blob/master/LICENSE.txt) |
| Kotlin, coroutines and serialization | Language runtime, concurrency and serialization. | Apache-2.0. [Kotlin](https://github.com/JetBrains/kotlin/blob/master/license/LICENSE.txt) · [Coroutines](https://github.com/Kotlin/kotlinx.coroutines/blob/master/LICENSE.txt) · [Serialization](https://github.com/Kotlin/kotlinx.serialization/blob/master/LICENSE.txt) |

The APK includes the [Android Linux Runtime integration at revision `b6fffc8`](https://github.com/shiaho777/android-linux-runtime/tree/b6fffc8e7489a369d534e7b2e6502e4bb8479131), with AndMX changes in [linux-runtime](linux-runtime). The [preparation script](linux-runtime/tools/prepare.py) pins the exact engine and Alpine inputs by SHA-256.

| Runtime component | Source and license |
| --- | --- |
| Android Linux Runtime integration | [Original source license](linux-runtime/LICENSE) |
| Android QEMU port and native dependencies | [QubeVM 7.1.5 build recipe, source and license](https://github.com/rhn-1k/QubeVM/tree/a45126697776e1efd4c8d72b94335e88590492ef) |
| QEMU 11.1.3 | [QEMU source and license](https://github.com/qemu/qemu/tree/v11.1.3) |
| Alpine Linux 3.24.4 kernel, initramfs and base system | [Package sources](https://gitlab.alpinelinux.org/alpine/aports/-/tree/v3.24.4) · [Matching ARM64 binaries](https://dl-cdn.alpinelinux.org/alpine/v3.24/releases/aarch64/) |
| Go standard library in the guest bridge | [Go source and license](https://go.dev/LICENSE) |

Bundle corresponding sources and notices for the pinned engine and Alpine components when distributing the APK.

Direct dependency declarations and version pins are in [the app build](app/build.gradle.kts) and [the Gradle catalog](gradle/libs.versions.toml).
