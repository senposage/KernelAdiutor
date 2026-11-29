# T227U Kernel Adiutor dictionary trainer

In Virtual Memory, tap **Train an LZ4 dictionary** and select up to
four apps. KA takes small samples from resident writable anonymous
pages in their main processes with a 30-second wait between rounds. It skips
duplicate and repeated-fill pages and collects up to 2,048 usable pages
in total, even if a single app supplies them. Sampling stops at that
limit or with **Stop sampling**. At least 128 usable pages are needed
to build if you stop early.

Check **Auto** at the top of the workload picker to rotate through running
launcher app main processes and Android System (`system_server`). In
Auto mode, check the processes to exclude. KA remembers those exclusions
when you start a session. Auto samples up to four sources per round and
keeps the same 2,048-page total limit. Android System can also be selected
in manual mode.

Use **Build when idle** after closing the workload. KA checks idle CPU
time and available RAM before building. If the tablet is too busy, it
keeps the samples in memory so you can retry. A successful build saves
exactly 16 KiB of trained LZ4 content. The notification shows
progress and has actions to stop sampling, build, or discard the samples.
After completion it can start another session with the same apps.

Results show dictionary size, total usable pages, and the two largest
contributors by unique-page count. Candidate filenames use short
contributor names and a local timestamp, for example
`asphalt_system_11_27_4_47pm.dict`. A same-minute collision adds a number
before the extension. All candidates live
in `Download/KernelAdiutor` beside any existing dictionaries. Tap the
**LZ4 dictionary** card to choose a file or plain LZ4. The choice takes
effect the next time KA initializes ZRAM via Apply on Boot or **Apply
ZRAM size**. Already active boot swap is left alone. KA keeps the
contributor report in its settings under the original filename.

Keep dictionaries from personal workloads local. They can contain
fragments from the selected apps' memory. Complete rounds are checkpointed
in a root-only tmpfs directory. If Android kills KA, the trainer can
resume from the last complete round when the service restarts. If Android
leaves the service stopped, reopen KA and tap **Resume LZ4 training**.
Saving or discarding a session clears its checkpoint. A tablet reboot
clears all volatile checkpoints.

## Build

From the KA checkout in WSL, run `sh tools/build_zram_trainer.sh`.
The script builds an ARM64 helper with the AArch64 GCC cross compiler.
It uses Zstandard v1.5.7 pinned to `f8745da6ff1ad1e7bab384bd1f9d742439278e99`
and LZ4 v1.10.0 pinned to `ebb370ca83af193212df4dcbadcc5d87bc0de2f0`.
Then run `gradlew.bat --offline :app:assembleDebug` on Windows. The
generated helper and both upstream licenses are embedded in the APK.

Local artifact: `E:\KA-Trainer.apk`

APK SHA-256: `7f73e4f8bb48843a756e8d466b981d8cc629ec43827abfd28d7a0ca3bab38d5c`

Auto update: `E:\KA-Trainer-Auto.apk`

APK SHA-256: `f57d35746fc1b4a588e5118991671d402a1a033229db84f9990dbd6e2d0fa314`

30-second update: `E:\KA-Trainer-30s.apk`

APK SHA-256: `bff83eb14346d129b9e4caec26b2cc2e9d39b65093e9a50aabf417b2d1880d09`

Full-capacity update: `E:\KA-Trainer-Full.apk`

APK SHA-256: `d6999647791e970eef4fa8b661afcb82167dba0cdf98a81ad3780d253462458e`

Checkpoint recovery update: `E:\KA-Trainer-Resume.apk`

APK SHA-256: `950af4c4a0939b5bf22ff09f6aaf3aa0805605aa2cc49ea6b5e08e8141ca6a63`

The signed APK is installed on the tablet and published as
`KernelAdiutor-T227U-ZRAM.apk` in the
[T227U KA prerelease](https://github.com/senposage/KernelAdiutor/releases/tag/t227u-ka-lz4d).
The installed and downloaded APK hashes matched `E:\KernelAdiutor-T227U-ZRAM.apk`.
The active 16,235-byte test dictionary survived the app update with
zero ZRAM I/O errors.

## Verification

- The ZRAM setup harness passed named-file selection, plain LZ4,
  fallback, active-swap protection, and failed swapoff.
- The SM-T227U captured 768 synthetic pages, of which 474 were usable,
  and generated a 16,294-byte raw dictionary. Its live dictionary
  remained 16,384 bytes.
- The installed KA UID could start the ARM64 helper from its private
  cache through KernelSU. The new APK's interactive notification and
  picker were not exercised on the tablet.
- The debug APK signature verified and matched the previous T227U KA APK.
- The Auto update was installed on the T227U. The workload picker
  showed the Auto checkbox, exclusion mode, and the Android System
  entry. The ZRAM setup harness passed again.
- The full-capacity trainer produced exactly 16,384 raw bytes from 2,048
  synthetic pages in WSL, and an LZ4 compression round trip passed.
- On the tablet, a synthetic checkpoint rejected a partial write,
  committed a complete record atomically, and prevented reads from
  the unprivileged KA UID. In WSL, the native trainer rejected short
  and oversized checkpoint streams and emitted a full 16 KiB dictionary
  from 2,048 complete records.
- Android reported `LOW_MEMORY` for the original sampler exit.
  Android's service restart and UI recovery still need an end-to-end
  test with the recovery APK.

## T227U CPU hotplug recovery

- On build #30, the tablet reported CPUs 0, 5, and 6 online.
  The KA settings still held 18 writes and permission changes for
  legacy per-core online controls. The saved commands disabled CPUs
  1–4 and 7 and gave those sysfs nodes read-only permissions.
- The settings were backed up and those 18 records were removed on the
  tablet. The CPU node permissions were restored and all eight CPUs
  came online. An unpinned eight-worker run advanced all eight CPU
  counters, including CPUs 4–7.
- Apply on Boot now skips the old T227U CPU online and permission
  commands. Legacy governor records resolve to the stable cluster
  policy path, and current T227U governor controls use that path.
  CPU usage reads the numeric CPU ID from each /proc/stat row.
- The host check covered missing CPU rows, a CPU coming online
  between samples, and command matching. The Windows offline debug
  build passed. The APK signer matched the previous T227U APK, and
  an in-place ADB install succeeded with all eight CPUs online.
- Local APK E:\KA-T227U-CPU.apk has SHA-256
  4dc4ab8d583d8afbe0cf667dcb95ec5fa2314060acfa97a3d20ed4855fa96317.

### Automatic cleanup in version code 263

- On T227U launch and Apply on Boot, KA queues a migration on its
  settings writer. It removes old CPU online and chmod commands
  from the CPU boot settings. The update writes to a temporary file
  and renames it after syncing. A run with no matching records leaves
  the file untouched.
- The matcher identified all 18 obsolete entries in the archived
  tablet profile, and the remaining profile matched the original
  manual cleanup. An in-place update on the tablet removed two
  harmless seeded records on launch, preserved all 32 existing
  settings, and left CPUs 0–7 online.
- Windows offline debug build and same-signer APK verification passed.
  Local APK E:\KA-T227U-263.apk has SHA-256
  5cc1d0674d195087dd1156e0f19f85aeb4942b2eb33e1cd87744a4cc1ce3dfd8.


## T227U shared VCORE in version code 264

- Source commit 23ad547 adds Shared VCORE to the T227U GPU page
  when the runtime voltage file is present. The picker offers
  800 mV stock, 806.25, 812.5, 818.75, and 825 mV. The app
  verifies a write against the programmed command before reporting
  it and reads the measured rail and active gear separately.
- The setting is live-only and stays outside Apply on Boot and
  saved profiles. The normal GPU frequency ceiling keeps its
  existing persistence behavior.
- Windows offline debug build and same-signer verification passed.
  An extracted host check covered missing endpoints, readback
  parsing, all five choices, a rejected write, a mismatched
  readback, and restoring the stock command. Kernel build #37
  independently reported 812.5 mV live at gear 0 under load.
- Local APK E:\KA-VCORE.apk has SHA-256
  9143cbdd7bda6ac3c1aee5f1c903f83716ae4d6beb03fe090394d597a154f473.
  The APK was staged while the tablet was running Asphalt.


## Numeric VCORE input in version code 265

- Source commit 37a51fd replaces the fixed picker with a numeric
  input in mV. It reads dvfsrc_top_vcore_max_uv from the kernel and
  falls back to 825 mV for the previous ABI. The preview rounds down
  to the next valid 6.25 mV hardware step. The kernel readback
  remains the source for both the programmed and actual values.
- The host harness verified decimal and comma input, sub-step
  rounding, both ceilings, out-of-range entries, valid kernel
  steps through 900 mV, matching and mismatching write readbacks,
  and the stock reset. Offline build and same-signer verification
  passed. Installed version code 265 in place on the T227U while
  it was running kernel build #37.
- Local E:\KA-265.apk SHA-256
  5aa1c89e5d86410e71b11bfba8f681c709f4cd571edc451fa4c48960813b8fc4.
  The 900 mV kernel limit in build #38 was verified on the host.


## Kernel-owned VCORE limits in version code 266

- Source commit 6d73198 drops the hard-coded fallback and
  application-side range enforcement. KA displays the ceiling when
  the kernel publishes one. It still previews the 6.25 mV hardware
  step and confirms the kernel readback after a write.
- An offline Windows build, same-signer verification, and in-place
  install of version code 266 passed. The host harness passed with
  a missing limit file, with a 900 mV published limit, and with
  simulated kernel acceptance and rejection of the requested step.
  The tablet was running #37 during installation. That kernel
  still enforces 825 mV. Build #38 publishes its 900 mV test limit.
- Local APK E:\KA-266.apk SHA-256
  658ee1f6d2ee7ca63c0667eefe7b5520703bd2a018ae49cfa975fd1a60183f96.


## Shared VSRAM in version code 267

- Source commit 5af9306 adds a numeric Shared VSRAM control to
  the T227U GPU page. It verifies the SRAM regulator readback
  and floor state after writes, shows the live rail difference,
  and displays kernel limits when present. The settings are
  live-only.
- The host test checked both the #41 and #42 VSRAM responses,
  mismatch and rejection handling, stock reset, and the existing
  VCORE behavior. Offline Windows build and same-signer
  verification passed. Version 267 installed in place while the
  tablet was still running #41.
- Local APK E:\KA-SRAM.apk SHA-256
  c8545b58a71d8e6cda89b5eae9b70ddd4f4352a57a202bad6ca49fbe6d2ba5fc.
  The kernel owns the rail limit. The 75 mV minimum is introduced
  in build #42.

## GPU rail boot restore in version code 268

- Source 1d26cccf87b548e5da86eeaa2c43c97a3648589c. The verified
  Shared VSRAM and Shared VCORE targets are saved together.
  KA 267 did not record those writes in its GPU boot settings.
  Apply a rail value once after upgrading to save the pair.
- KA restores a raised VSRAM first and lowers VCORE before
  reducing VSRAM. A saved GPU clock ceiling runs after the pair
  verifies. The floors are 900 mV VSRAM and 800 mV VCORE, with
  a minimum 100 mV between programmed targets. Live VCORE
  remains a separate reading.
- The host harness checked ordering, persistence, the stock
  floors and gap, transient readback, and write failure. The
  offline build, matching signature, and in-place install passed.
  Boot replay remains pending hardware validation.
- Local E:\KA-Rails.apk SHA-256
  2edcbef76ab0fa3879d257ec81edd403ab8a7a94d0b94e79313537f3ccb3c613.

## VCORE offset mode in version code 269

- Source 001009428e7ae940b982de980557d8c521b90762. The Shared
  VCORE card offers an offset from the stock 800 mV target.
  It snaps the offset to the nearest 6.25 mV step and sets
  VSRAM to 100 mV above the resulting VCORE target. Both
  snapped absolute values are shown before writing.
- The separate manual VSRAM control can keep extra headroom
  and lowers VCORE first when necessary. A saved pair remains
  in the existing absolute-target format for boot replay.
- The new kernel advertises support for automatic rail staging
  during suspend. At the higher limit in build #52, +125 mV
  corresponds to 925 mV VCORE and 1,025 mV VSRAM.
- Offline build, signed install and the host rail checks
  passed. Checks covered half-step rounding, the 100 mV gap,
  manual extra headroom, and the extended voltage pair.
- Local E:\KA-Offset.apk SHA-256
  b97935c31c1c840b8ab31df84d57f99c0593a56315b7f18804ad1d8617aac4b2.

## Legacy GPU boot cleanup in version code 270

- Source 75a3b435ff72988b0931022bae45f2c624c16878. On kernels with shared VCORE control, KA removes
  settings for the retired per-bin GPU voltage controls. The boot
  dispatcher also ignores those setting IDs before running commands.
- The offline build and host tests passed. On the tablet running
  build #52, the in-place upgrade and app launch removed one old
  per-bin entry. The 1,000 mV / 900 mV rail pair and 1,000 MHz
  ceiling were preserved. The boot profile was not replayed for
  this check.
- E:\KA-Clean.apk and the copy in the tablet's Downloads have SHA-256
  2085e1db9fb22c7caeb7f5005cc4f5619e80330a4b2d10537516b6b193434715.

## LZ4-based dictionary selection in version code 271

- Source d6e51a5cc04b3576bc28306955769d64a0f1e8bf. The helper reserves
  every eighth page for validation. It trains two FastCover candidates
  and selects the 16 KiB raw dictionary that produces fewer bytes on
  those held-out pages using independent LZ4 blocks. The fallback can
  train from the full capture when the split leaves no usable candidate.
- The synthetic smoke tests verified exact size, deterministic output,
  checkpoint equivalence and byte-for-byte round trips. The ARM64 helper
  produced a 16 KiB dictionary on the tablet. APK 271 installed in place
  with the existing ZRAM swap and its 16 KiB dictionary still active.
- E:\KA-Train.apk and the copy in the tablet's Downloads have SHA-256
  df317f127630c1aaf90be02f8ac9b070776558b86c857e8c78b529a5d3e97138.

## Local timestamped dictionary names in version code 272

- Source 1c42016d1235350f3ce0650f7b94b99af174efc0. New dictionaries
  use a name such as asphalt_system_11_27_4_47pm.dict. A same-minute
  collision adds _2, _3 and so on. Reports use the assigned filename.
- The host tests checked compact labels, local time formatting,
  same-minute collision handling and both saved files' contents.
  The offline APK build and the Downloads copy checksum passed.
- E:\KA-Names.apk and the tablet copy have SHA-256
  9a7000a4157c3603f2b2611a890d04d4e62421386faa36d9c61387162d31b3ad.

## MT6765 CPU bounds in version code 273

- The CPU cards probe the requested-floor proc endpoint for each cluster.
  A numeric read gates the control because older kernels also create
  the big-cluster node, but reject its reads and writes.
- Each minimum is held under its own Apply on Boot key. The kernel
  supplies the valid OPP list and intersects user requests with the
  PPM thermal and power envelope.
- The offline Windows build, host adapter check, APK verification,
  and signer comparison with the installed app passed.
- E:\KA-CPU.apk SHA-256
  f34436ed7078118d4c4711da8de99a7eef3e52ef15c07ab15c205d4a4f7f33c3.
  The two live controls will be checked with the new kernel on device.

## Android per-app render scale in version code 274

- Source cf35d1b. The Grabbag GPU page adds a launcher app picker and
  reads Android Game Mode before enabling a percentage for the selected
  app. Android must report custom mode for the package. Accepts 30–100%
  in one-percent steps, with Native resolution at 100% and a separate
  Standard mode action. It writes only the selected app, carries forward
  any existing custom FPS override, and reads back the mode and scale.
  The game must be restarted for the new buffer size to take effect.
- The entry point is GPUFragment and the OS adapter is GameRenderScale.
  The host fixture exercised the real adapter with valid and rejected
  inputs, package validation, Standard mode, native and 83% scaling,
  and preservation of a 30 FPS override. Offline Windows debug build
  and the signing certificate comparison against KA 273 passed.
- On SM-T227U build #60, the APK installed in place, the GPU page
  displayed the app picker, and the app loaded the current Asphalt 85%
  override. Applying 83% from KA was verified through Android Game
  Mode and SurfaceFlinger after reopening Asphalt. The actual buffer
  was 1112 x 664. Returned the game to its previous 85% and verified
  the 1139 x 680 buffer. The scale was the only game setting changed.
- Local artifact E:\KA-Scale.apk, SHA-256
  21e423d93d09301569baeecf6639b2834347c9f32c0aa5460fc0aa8c2b791e5e.

## Live scaler controls and performance overlay in version code 275

- Source `21f7348d51613e76320c5f1260519ba92a6f8c1d`. The GrabBag
  GPU page groups the two supported SurfaceFlinger modes and Android's
  per-app render scale under Display scaling. `GameRenderScale` preserves
  the custom FPS override and verifies the selected package's active
  mode and saved scale before its optional force-stop and launch.
  `SurfaceFlingerUpscaler` measures the largest matching SurfaceView on
  the primary display, reads physical composition, and handles rotated
  crops. KA saves the last successful measurement for each app.
- `PerformanceSample` follows the top resumed app and reads actual
  presentation timestamps from its SurfaceView or main window. The
  average frame interval and FPS exclude pending and repeated buffers.
  Cluster load uses per-core CPU tick deltas. The clocks come from the
  CPU policies and GED. RAM and swap usage use `MemAvailable` and
  `SwapFree`. The overlay refreshes about once per second while awake,
  reads the global scaler every three seconds, and has a Stop action
  in its notification.
- Java 8 parser checks covered the real rotated layer dump, off and
  unsupported compositor responses, no fresh presentations, repeated
  buffers, CPU load, GED and memory. The offline build, APK signature
  verification, signer comparison with version 274 and in-place install
  passed. SDK target 27 was retained.
- On Android 14 LOS GSI and SM-T227U kernel
  `4.19.191-28847731-abT227USQSCEYE2 #60`, cold-launching Asphalt at
  50% produced a 670 x 400 source for a 1340 x 800 destination. After
  the user selected 80%, KA's own relaunch measured and stored
  1072 x 640 to 1340 x 800 with GSR1. The overlay window coexisted with
  CLIENT composition and `useGsr1=true`. During loading, a visible
  overlay sample showed 13.4 FPS and 74.8 ms.
- Loading the Scotland map killed the foreground KA process.
  `dumpsys activity exit-info` identified LOW_MEMORY at 19:22:25 on
  November 28, with 68 MB PSS and 83 MB RSS. This APK ran the overlay
  alongside the app UI and did not request service restart after a kill.
- Test APK SHA-256
  `d0efafe2bd2407072730b276a027173e81872a2940c64c34ef8e30c26296f727`.

## Memory-pressure recovery in version code 276

- Source `7db8b411f48ab229ecbd94f593b6650c58398a1e`. The manifest
  moves `PerformanceOverlay` to `:performance` so telemetry can run
  without the GPU and other KA screens resident. `GPUFragment`
  queries the service with ActivityManager across the process boundary.
  The service requests a sticky restart after a kill and closes its root
  session on explicit stop. It still requires the app's overlay permission.
- Rebuilt offline with Java 8 using the same Android SDK and signing
  identity, verified the APK, and installed it in place. While Asphalt
  stayed in the foreground, the dedicated process used 50,462 KiB PSS.
  Sending SIGKILL only to the overlay process caused Android to start
  a new PID and recreate the window in roughly two seconds. Asphalt
  continued under the same PID and GSR1 remained enabled. This tests
  the restart path. A fresh full map load under comparable memory
  pressure remains to be verified.
- Local artifact `E:\KA-Performance.apk`, SHA-256
  `3f82b22879bc97b2a814637666085b609109cb553329475da5efb29deaa8a84d`.
- Version 276 was visible on the Scotland race results screen after
  recovery. It reported 36.8 FPS, 27.2 ms, GSR1 and 1,252 of 2,039 MiB
  swap in use. The result-screen sample is a functional check.

## Compositor scaler selection in version code 277

- Source `7667b2e1033a55ac1e26b2f3b5e717d127c3c814`. To support
  matched comparisons on the T227U, `SurfaceFlingerUpscaler` reads the
  advertised filter list, keeps the 0.3-test Off and GSR1 fallback, and
  parses the new per-layer mode together with the actual HWC composition.
  `GPUFragment` uses the advertised choices for the picker and includes
  the measured layer mode after a relaunch. `PerformanceOverlay`
  displays the global active mode from the same adapter. Slider
  percentages, Android Game Mode behavior, and the overlay service
  recovery settings carry forward from 276.
- The Java 8 fixture passed legacy and expanded mode discovery, unknown
  mode handling, write readback, and rotated layer readback including
  DEVICE composition. Offline build, signature check against 276,
  in-place install, and the Downloads copy checksum passed on the
  SM-T227U running `4.19.191-28847731-abT227USQSCEYE2 #60`. The
  new mode picker depends on the matching 0.4-test SurfaceFlinger
  module at boot. Live composition of the additional modes is pending.
- `E:\KA-Scalers.apk` SHA-256
  `048002787df2dee3d692e940aa7b3f4b3f5c385ef4ab4561b1dd915f855baf16`.
- With 0.3-test still active on the tablet, the KA 277 GPU picker
  displayed Off and GSR1 and retained the live GSR1 setting. This
  verifies the legacy fallback through the app.

## Authoritative Android render scaling in version code 278

- Source `7b2c8e8c75e6a475eb178af4f8737f09c88093d5`. A saved 80%
  Custom record survived reboot while Android selected Standard.
  KA now registers an explicitly selected Custom override in Android's
  base game-overlay profile before applying the saved percentage. This
  keeps it visible to boot-time Game Manager validation. The registration
  retains other mode records and the active Custom FPS override. Clear
  override selects Standard and removes only KA's registration and
  saved target.
- `GPUFragment` saves verified scale and filter choices. `ApplyOnBoot`
  handles the typed display settings separately from optional GPU
  clock tuning and validates the Game Manager and SurfaceFlinger
  readbacks. A running game can be relaunched explicitly from the GPU screen.
- Host fixtures verified registration, idempotent reuse, clearing,
  preservation of OEM modes and FPS, rollback after a rejected write,
  and filter restore. The offline build, matching signature and
  in-place upgrade passed. On the tablet, the normal KA action saved
  both the 80% target and the user's GPU bilinear choice. KA relaunch
  produced 1072 x 640 to 1340 x 800 with CLIENT composition and
  bilinear. A DeviceConfig refresh preserved Custom and the buffer.
  Restore of the saved filter on a full reboot is pending.
- `E:/KA-ScalePin.apk` SHA-256
  `716d6ad1ebc3ff7eaef7bca8de1a2298d51a577feefb074f6231d8c464021abc`.

## Additional scaler selections in version code 279

- Source `385df97f9da48e5967b2bf8c256e3e52dd917817`. Adds Lanczos-2
  and Catmull-Rom to the dynamic picker, overlay, verified layer
  readback, and existing saved-mode handling. They become available
  when the compositor advertises them.
- The offline build and signer comparison with 278 passed. The host
  adapter check exercised all eight advertised options and both new
  command readbacks. The live tablet validation through the normal
  entry point was on 278 and the six-option 0.4-test compositor. The
  279 and 0.5-test pair awaits a module boot and gameplay comparison.
- `GrabBag-KA.apk` SHA-256
  `eaf442a5c223d44ecbb1c357f52e17358b7df99208267e00c61ca29d548a039a`.
  This is the shared app in `E:/GrabBag-2026-11-28.zip`.
