# Bundled PRoot Native Binaries Provenance

All native PRoot binaries bundled inside `app/src/main/jniLibs/` were downloaded directly from the official Termux APT repository (`https://packages.termux.dev/apt/termux-main/`), verified against the APT index `.deb` SHA-256 checksums, and extracted from `data.tar.xz` without binary patching (`no patchelf`).

## Runtime Linkage Design

Android only extracts `lib*.so` files from `jniLibs/<abi>/` into `applicationInfo.nativeLibraryDir`. Because `libproot.so` declares `DT_NEEDED` on `libtalloc.so.2` and `libandroid-shmem.so`, `ProotCommandBuilder` creates a per-environment staging directory (`lib-stage/`) at runtime containing:

- `libtalloc.so.2` -> `<nativeLibraryDir>/libtalloc.so`
- `libandroid-shmem.so` -> `<nativeLibraryDir>/libandroid-shmem.so`

and launches `libproot.so` with `LD_LIBRARY_PATH=<lib-stage>` and `PROOT_LOADER=<nativeLibraryDir>/libproot-loader.so`.

## Termux Packages & Checksums

Fetched on `2026-11-30` from `https://packages.termux.dev/apt/termux-main/`.

### ABI: `arm64-v8a` (`aarch64`)

| Target File (`app/src/main/jniLibs/arm64-v8a/`) | Archive Member | Termux Package & Version | License | Extracted Size | Binary SHA-256 |
|---|---|---|---|---:|---|
| `libproot.so` | `./data/data/com.termux/files/usr/bin/proot` | `proot` `5.1.107.102` | `GPLv2+` | 259,832 B | `3621937c1c5a98d0d39ca599af573a6bc15128690606d535e8b05da00cec4f41` |
| `libproot-loader.so` | `./data/data/com.termux/files/usr/libexec/proot/loader` | `proot` `5.1.107.102` | `GPLv2+` | 18,136 B | `1da54355333cca3fb6ee10e3b82a24df24fb230c99241ce83809bf9e240609b5` |
| `libtalloc.so` | `./data/data/com.termux/files/usr/lib/libtalloc.so.2` (resolved) | `libtalloc` `2.5.0` | `LGPL-3.0+` | 33,592 B | `742b438c4d09e276985a61d44164c9de207b6d8cc268f3018cb3001961bcb309` |
| `libandroid-shmem.so` | `./data/data/com.termux/files/usr/lib/libandroid-shmem.so` | `libandroid-shmem` `0.7` | `Apache-2.0` | 14,432 B | `84475798e07c8174dbbfaec70a827fdb02f19ffa69a589380c13e7507fd0e731` |

Source `.deb` archives (`aarch64`):
- `proot_5.1.107.102_aarch64.deb` — `https://packages.termux.dev/apt/termux-main/pool/main/p/proot/proot_5.1.107.102_aarch64.deb`
  - `.deb` SHA-256: `10a394b585c2fc2b2c8502544f4e5f1be581dc8bfff79e8ba62f16207423e030`
- `libtalloc_2.5.0_aarch64.deb` — `https://packages.termux.dev/apt/termux-main/pool/main/libt/libtalloc/libtalloc_2.5.0_aarch64.deb`
  - `.deb` SHA-256: `556591f43bb773ad8777e1a29522640866a55f95dab71914418b94a8c58ad5a7`
- `libandroid-shmem_0.7_aarch64.deb` — `https://packages.termux.dev/apt/termux-main/pool/main/liba/libandroid-shmem/libandroid-shmem_0.7_aarch64.deb`
  - `.deb` SHA-256: `0da3a24d558b93c92bcf8d611e0826a99ff96e396b148e6cdf33b47c47c57ff6`

### ABI: `x86_64`

| Target File (`app/src/main/jniLibs/x86_64/`) | Archive Member | Termux Package & Version | License | Extracted Size | Binary SHA-256 |
|---|---|---|---|---:|---|
| `libproot.so` | `./data/data/com.termux/files/usr/bin/proot` | `proot` `5.1.107.102` | `GPLv2+` | 277,144 B | `3dd2e5b23aee8dd8588750117f03b1b7971314e7457067af803d78d57306391d` |
| `libproot-loader.so` | `./data/data/com.termux/files/usr/libexec/proot/loader` | `proot` `5.1.107.102` | `GPLv2+` | 18,368 B | `a836b0569c84b1661333d16bacf6b396ff08fea816a5c936a82e08ddeeca8341` |
| `libtalloc.so` | `./data/data/com.termux/files/usr/lib/libtalloc.so.2` (resolved) | `libtalloc` `2.5.0` | `LGPL-3.0+` | 32,536 B | `7fa6722a4320495b1b85832fc7fd02de0cb367b45f116c1921b2830a6936da90` |
| `libandroid-shmem.so` | `./data/data/com.termux/files/usr/lib/libandroid-shmem.so` | `libandroid-shmem` `0.7` | `Apache-2.0` | 14,368 B | `092926060298acd3778e6239033d7aef1280dcb59aebe021a3719612e6a3465f` |

Source `.deb` archives (`x86_64`):
- `proot_5.1.107.102_x86_64.deb` — `https://packages.termux.dev/apt/termux-main/pool/main/p/proot/proot_5.1.107.102_x86_64.deb`
  - `.deb` SHA-256: `2497064226c15971be8131c7facead94a06c225347796326a383c832dca57758`
- `libtalloc_2.5.0_x86_64.deb` — `https://packages.termux.dev/apt/termux-main/pool/main/libt/libtalloc/libtalloc_2.5.0_x86_64.deb`
  - `.deb` SHA-256: `b8c6d95f20075dc1f9ec6573575b2444e8d526e48e0d8d6d5cf4e071e6e06530`
- `libandroid-shmem_0.7_x86_64.deb` — `https://packages.termux.dev/apt/termux-main/pool/main/liba/libandroid-shmem/libandroid-shmem_0.7_x86_64.deb`
  - `.deb` SHA-256: `ffa9e4c87467b158b148d0ff92dda796aa038276c2075af3269cdcdb06f25797`
