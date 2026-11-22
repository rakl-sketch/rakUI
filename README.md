# rakUI v1.0

UI server tanpa inventory chest untuk Paper 1.21 - 1.21.11 (Java 21, Paper API murni, tanpa NMS).
Gambar/tombol memakai display entity yang hanya terlihat oleh pemain yang membuka UI, kursor mengikuti yaw/pitch,
texture lewat resource pack yang digenerate otomatis. Pemain Bedrock (Floodgate) otomatis mendapat form.

## Build
`mvn -B package` -> `target/rakUI-1.0.jar` (taruh di `plugins/`). Softdepend: Vault, PlaceholderAPI, floodgate.

## Pemakaian cepat
1. Edit `plugins/rakUI/config.yml`: `editor.public-host`, `resource-pack.host` (IP/domain server), buka port `editor.port` (8080) dan `resource-pack.port` (8081).
2. `/ri editor` -> buka link di HP, buat UI, Publish.
3. `/ri open <ui>` (permission `rakui.open.<ui>`). Demo: `/ri open demo`. Shift = tutup.

## Folder
- `png/` texture (nama a-z 0-9 _), `code/` satu file .yml per UI, `pack/` hasil resource pack + `pack.sha1`.

## Format UI (ringkas)
Lihat `code/demo.yml`. Trigger: `left`, `right`, `hover` (elemen), `open`, `close` (UI).
Aksi: command, console, open, close, back, message, actionbar, sound, set, delay, loop, page, money, if/then/else.
Kondisi: perm, money, placeholder, var, cooldown, has-item (+ `not: true`).
Placeholder: `{player} {ui} {page} {pages} {namavar}` dan `%papi%`. Rumus: `{coins}+1`.

## Catatan
- Klik: arahkan kamera ke area UI, klik kiri/kanan (hitbox Interaction tak terlihat menangkap klik tangan kosong).
- Jika gambar elemen `item` terbalik: `cursor.flip-items: true`.
- Aksi `console` = hak penuh; token editor hanya diberikan lewat `/ri editor` (permission `rakui.editor`).
- `/ri validate` menampilkan error beserta nomor baris.
