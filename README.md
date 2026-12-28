<div align="center">

<img src="site/assets/icon-192.png" width="96" alt="Revive360 icon">

# Revive360 – for Gear 360

**Your Samsung Gear 360 works again: with any Android phone, free, and with no Samsung account.**

[![Latest release](https://img.shields.io/github/v/release/simoneluconi/Revive360?label=release&color=1a73e8)](https://github.com/simoneluconi/Revive360/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/simoneluconi/Revive360/total?color=1a73e8)](https://github.com/simoneluconi/Revive360/releases)
[![Android 10+](https://img.shields.io/badge/Android-10%2B-3ddc84?logo=android&logoColor=white)](https://play.google.com/store/apps/details?id=com.simoneluconi.revive360)
[![License: GPL v3](https://img.shields.io/badge/license-GPL--3.0-blue)](LICENSE)

[**Website**](https://simoneluconi.github.io/Revive360/) ·
[**Install guide**](docs/INSTALL.md) ·
[**Releases**](https://github.com/simoneluconi/Revive360/releases/latest) ·
[**Privacy**](https://simoneluconi.github.io/Revive360/privacy/)

<a href="https://play.google.com/store/apps/details?id=com.simoneluconi.revive360"><img src="https://play.google.com/intl/en_us/badges/static/images/badges/en_badge_web_generic.png" height="72" alt="Get it on Google Play"></a>

<br>

<img src="docs/screenshots/home.png" width="19%" alt="Home: the camera, its battery and card, and the shutter">
<img src="docs/screenshots/settings.png" width="19%" alt="Camera settings">
<img src="docs/screenshots/liveview.png" width="19%" alt="Live view">
<img src="docs/screenshots/gallery.png" width="19%" alt="The photos and videos on the camera">
<img src="docs/screenshots/viewer360.png" width="19%" alt="The 360 viewer, framing a normal photo">

</div>

---

Samsung has stopped supporting the Gear 360, and its apps no longer work on today's phones,
which leaves a good 360° camera unusable. **Revive360** brings it back: a free phone app plus a
small add-on for the camera, and the camera does everything it used to, and a bit more.

## ✨ Features

| | |
|---|---|
| 📸 **Shoot from your phone** | Photos, videos, time-lapses and looping videos, from the home screen or straight from the live view. |
| 👀 **Live view** | See what the camera sees before you shoot, with the recording time shown while it records. |
| ⚙️ **Every setting** | Lens, size, self-timer, exposure, white balance and more. |
| 🖼️ **Your photos and videos** | Copy them to the phone or delete them from the camera, one or many at a time. |
| 🌐 **Real 360° photos** | Ready for Google Photos and any other 360° viewer. |
| 🎞️ **RAW → DNG** | Something Samsung's app never had: the sensor data of both lenses, turned into a DNG for Lightroom and other raw editors. |
| 🪐 **Normal photos from a 360° one** | Look around, straighten, frame it as you like, or make a "little planet". |
| 🌍 **In your language** | English, Italian and French, with a setting to pick one other than the phone's. |

<details>
<summary><b>More about RAW</b></summary>

<br>

With "Also save RAW" on, the camera keeps the sensor data of both lenses next to every 360° photo.
The app turns it into a DNG, one photo or many at once.

| | Gear 360 (2016) | Gear 360 (2017) |
|---|---|---|
| Bit depth | 12-bit | 10-bit |
| Size per photo | about 60 MB | about 34 MB |

RAW is for 360° photos; in low light it has no noise reduction. Scripts to make the DNGs on a
computer instead are in [tools/raw/](tools/raw/).

</details>

## 💡 Why Revive360

- **📱 Any Android phone**: Android 10 or later, of any brand, not only Samsung.
- **🔗 Pairs by itself**: the phone finds the camera over Bluetooth and sets up the Wi-Fi. Nothing to type.
- **🔒 Private**: the phone talks straight to the camera. No account, no cloud, no ads, nothing goes to the internet.
- **🔋 Saves the battery**: the camera's Wi-Fi is on only while the app needs it.
- **↩️ Can be undone**: Samsung's original software goes back on the camera the same way.

## 📷 Supported cameras

| Camera | Model | Status |
|---|---|:---:|
| Gear 360 (2016) | SM-C200 | ✅ Tested end to end |
| Gear 360 (2017) | SM-R210 | ✅ Tested end to end |

Any firmware: installing ours also updates the camera to Samsung's last one.

## 🚀 Get started

Setting it up takes about half an hour, once. You need the camera, its microSD card, an Android
phone and a computer with a card reader.

1. **Get the app** from [Google Play](https://play.google.com/store/apps/details?id=com.simoneluconi.revive360),
   or download the APK from the [latest release](https://github.com/simoneluconi/Revive360/releases/latest).
2. **Set up the camera**: copy a few files from the
   [latest release](https://github.com/simoneluconi/Revive360/releases/latest) to the camera's card
   and switch it on, in two or three short steps. The **[install guide](docs/INSTALL.md)** says
   which files and when, or how to build them yourself with one script.
3. **Open the app** and follow it: it finds the camera and connects on its own.

> [!WARNING]
> Changing the camera's software is at your own risk. Samsung's original software can always be
> put back the same way: the [install guide](docs/INSTALL.md) explains how.

## ❓ FAQ

<details>
<summary><b>Do I need a Samsung phone or a Samsung account?</b></summary>
<br>
No. Any Android phone with Android 10 or later works, and there is no account of any kind.
</details>

<details>
<summary><b>Will I lose the photos on the card?</b></summary>
<br>
No. The setup adds files to the card's main folder; the photos already on it stay.
</details>

<details>
<summary><b>Is there an iPhone version?</b></summary>
<br>
Not for now: the app is Android only.
</details>

<details>
<summary><b>Something does not work. Where do I ask?</b></summary>
<br>
Open an <a href="https://github.com/simoneluconi/Revive360/issues">issue</a>: say which camera
and which phone you have, and what happened.
</details>

## 🛠️ For developers

- **How it works, how to build it and how to add other cameras**: [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md)
- **How the RAW capture was found and what the files contain**: [docs/firmware/14_raw_capture.md](docs/firmware/14_raw_capture.md)
  (the 2017: [docs/firmware/15_r210_port.md](docs/firmware/15_r210_port.md#5-raw))
- **DNGs on a computer**: [tools/raw/](tools/raw/)

Contributions are welcome: issues and pull requests both.

## 📄 License

Free software under the [GNU GPL v3](LICENSE).

Revive360 is an independent project, not made, affiliated with or endorsed by Samsung. Samsung
and Gear 360 are trademarks of Samsung Electronics; they are used here only to say which camera
the app works with.

The app and the website use the [Manrope](https://github.com/googlefonts/manrope) font, under the
[SIL Open Font License 1.1](docs/manrope-OFL.txt).
