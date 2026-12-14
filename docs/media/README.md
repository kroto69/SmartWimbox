Taruh screenshot/GIF untuk README di sini (nama file sesuai tabel Screenshots di README.md):
process.png, diagnosis.png, iface-live.png, pantau.png, demo.gif.
Pastikan nama pelanggan asli tidak terlihat (pakai Privasi ketat atau blur).
Rekam dari HP: `adb shell screenrecord /sdcard/demo.mp4`, lalu `adb pull /sdcard/demo.mp4`.
GIF: `ffmpeg -i demo.mp4 -vf "fps=12,scale=360:-1:flags=lanczos" -loop 0 demo.gif`.
