# HyperOS 3 / HyperOS 4 screenshot profile matrix

This report records metadata and the minimum descriptor evidence used by the checked-in schema-v2
profiles. It intentionally contains no decompiled source, screenshots, pixels, or OCR text.

## Supplied APK provenance

All seven supplied APKs verify with the same signer certificate:

- DN: `EMAILADDRESS=miui@xiaomi.com, CN=MIUI, OU=MIUI, O=Xiaomi, L=Beijing, ST=Beijing, C=CN`
- SHA-256: `c9009d01ebf9f5d0302bc71b2fe9aa9a47a432bba17308a3111b75d7b2149025`

| versionCode | min/target SDK | SHA-256 | disposition |
|---:|---:|---|---|
| 10300008 | 25/30 | `cc341018e845babf48efde3ccbd39733834f80fab1f22088ccd4364a78588a02` | evolution reference only |
| 10400076 | 33/33 | `5b436cca3119024664d06344fb3ea0f970f4246068eec7d3852aca1190009546` | evolution reference only |
| 10503050 | 34/35 | `c364280dc75888103e4798f53b1cd03bcacbff21f40e725910bf2abae7146b89` | evolution reference only |
| 10602030 | 34/35 | `56fc0ea65d187bc972c6857a4a5aba315690f4adc66855b153c06c692e6bfd6b` | HyperOS 3 static profile |
| 10602034 | 34/35 | `2ff3bb803ca82cf9ff78cd08082e67db9cd33179a93831b47327b79d400931ed` | HyperOS 3 static profile |
| 10602036 | 34/36 | `5929cc42935ceaac6e7c4dd53a04c011a590f560dc3412359eae541200ee2eff` | HyperOS 3 static profile |
| 10603037 | 34/36 | `97ff22c9809b110af3344c3333b69c79b64fc8077d63dab27d6dee3f5aca5646` | HyperOS 4 experimental profile |

The previously device-verified `10602018` baseline remains a supported profile, but its APK is not present
in the original supplied APK set (now stored locally in `re-artifacts/apks`), so this report does not invent a file hash for it. A separately pulled baseline APK may exist elsewhere under `re-artifacts/`.

## Descriptor evidence

| versionCode | crop | rectangle touch | UI/controller | dispatcher |
|---:|---|---|---|---|
| 10602018 / 10602030 | `s2.a#c(...)` | `r2.c#onTouch(View,MotionEvent)` | `q2.a#a(View)`, `p2.o(Context,int,float[],Handler)` | `TakeScreenshotService$e#handleMessage(Message)` |
| 10602034 / 10602036 | `u2.a#c(...)` | `t2.c#onTouch(View,MotionEvent)` | `s2.a#a(View)`, `r2.o(Context,int,float[],Handler)` | `TakeScreenshotService$e#handleMessage(Message)` |
| 10603037 | `T0.a#c(...)` | `S0.c#onTouch(View,MotionEvent)` | `i1.w#w(int,RectF,i1.w$a)`, `i1.j(Context,int,RectF,Executor)` | `TakeScreenshotService#i(Message):boolean` |

HyperOS 4's `i1.w$a#i()` native callback excludes the partial overlay, dismisses it, and sends Xiaomi's
full-screen capture broadcast. `i1.w$a#c(int)` is the native action/dismiss callback. These are profile-bound
and structurally checked before installation.

Run `scripts/re/verify-hyperos-profiles.ps1` with Java 17 and Android command-line tools to compare the
checked-in profiles against the supplied APK DEX descriptors. Any missing critical descriptor fails the run.
