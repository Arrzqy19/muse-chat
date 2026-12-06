# Muse Chat

Aplikasi Android bergaya WhatsApp untuk mengobrol dengan beberapa akun Muse (muse.ai) dalam satu aplikasi — dan membuat akun-akun itu saling mengobrol otomatis.

> Pengganti aplikasi lama "Muse Multi Agent" / "Muse Holder". Tampilannya dibuat seperti WhatsApp: daftar chat, gelembung pesan, dan chat grup untuk relay antar Muse.

## Cara kerja (jujur)

Muse **tidak menyediakan API login publik**, jadi aplikasi ini **tidak** masuk ke akun muse.ai lewat API. Cara masuknya: tiap akun dibuka lewat WebView ke muse.ai dan pengguna masuk dengan akun Google-nya sendiri, seperti masuk lewat browser. Sesi (cookie) tiap akun disimpan terpisah di perangkat ini saja (Room), lalu dipulihkan saat akun itu dibuka lagi — sesi antar akun tidak pernah tercampur. Kredensial, token, dan cookie tidak pernah dikirim ke mana pun.

## Fitur

- **Daftar chat (layar utama)**: seperti WhatsApp — baris chat berisi avatar huruf awal, nama, pratinjau pesan terakhir, jam (HH:mm / Kemarin / dd/MM), dan badge jumlah pesan belum dibaca. Bar atas bertuliskan "Muse Chat" dengan tombol **+** (tambah akun), **☰** (kelola akun), dan **↻** (refresh sesi).
- **Chat 1 lawan 1**: satu chat per akun Muse (mis. "Sofia", "cosmo"). Tulis pesan di kolom input bawah, ketuk tombol kirim bulat — pesan dikirim ke sesi Muse akun itu lewat WebView tersembunyi, dan balasannya tampil sebagai gelembung. Thread tiap Muse tersimpan, jadi riwayat tetap ada setelah aplikasi dibuka lagi.
- **Chat grup "Sofia + Cosmo"**: muncul otomatis kalau minimal 2 akun masuk. Tulis topik/pesan pertama, ketuk **Mulai Obrolan** — aplikasi merelay percakapan antar sesi Muse akun-akun itu secara bergiliran (kirim ke satu Muse, ambil balasannya, kirim ke Muse lain, begitu seterusnya) dan menampilkannya di satu log obrolan bersama dengan nama + avatar pengirim. Ketuk **Berhenti** untuk menjeda.
- **Tambah Akun**: WebView ke muse.ai, masuk dengan Google, lalu ketuk **Simpan Akun Ini**. Halaman login selalu dimulai bersih (semua cookie WebView dihapus dulu) supaya akun kedua bisa masuk tanpa harus mengeluarkan akun pertama. Maksimal 10 akun.
- **Kelola Akun** (tombol ☰): daftar akun dengan avatar, nama, email, status "Aktif — terakhir <tanggal jam>", tombol **Buka** (workspace web Muse akun itu, layar penuh), **Edit** (ganti nama), **Hapus**, dan **Keluar sesi** (hapus sesi akun itu).
- **Refresh**: memeriksa ulang apakah sesi tiap akun masih aktif.

## Chat & relay — catatan penting

Pesan dikirim dengan mengotomasi chat web Muse lewat WebView tiap akun (JavaScript bridge / DOM): mengisi kolom chat, mengirim pesan, lalu membaca balasan terbaru. Sebelum mengirim, aplikasi selalu **menunggu kolom chat benar-benar muncul** (poll tiap 2 detik, maks 60 detik, karena Muse adalah SPA) dan **mendeteksi halaman landing** ("Muse dari Meta — Dapatkan di Play Store"): kalau yang tampil halaman landing, berarti sesi akun sudah keluar dan aplikasi memberi tahu hal itu, bukan error yang membingungkan.

Cookie sesi juga **diverifikasi sudah terpasang** sebelum halaman dimuat, dan dipulihkan **per pasangan `name=value` satu per satu** — karena `CookieManager.setCookie()` hanya menerima satu pasangan per panggilan; kalau seluruh string `"a=b; c=d"` dikirim sekaligus, pasangan setelah `;` pertama dianggap atribut dan hilang, sehingga sesi tidak pulih.

Karena struktur DOM web Muse bisa berubah sewaktu-waktu, pengiriman bersifat **best-effort dan rapuh**: kalau elemen chat tidak ditemukan atau tidak ada balasan dalam batas waktu, aplikasi berhenti dan menampilkan pesan yang jelas menyebut akun mana yang gagal dan kenapa — tidak pernah memalsukan balasan. Tiap pengiriman, sesi WebView diganti ke akun yang sedang berbicara (cookie diganti lalu halaman dimuat ulang), jadi satu pengiriman butuh beberapa detik.

## Teknologi

Kotlin + Gradle Kotlin DSL + Jetpack Compose / Material 3 + MVVM + Room. minSdk 26, targetSdk/compileSdk 34, AGP 8.5.2, Kotlin 1.9.24, Gradle 8.7. Paket `com.nusadigital.musechat`.

## Build

```bash
./gradlew assembleDebug
```

APK hasil build: `app/build/outputs/apk/debug/app-debug.apk`

Syarat: JDK 17, Android SDK (compileSdk 34, minSdk 26).

## Ambil APK dari GitHub Actions

Buka tab **Actions** di repo ini → pilih run terbaru yang hijau → unduh artifact **`muse-chat-debug-apk`**.
