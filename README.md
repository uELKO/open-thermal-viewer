# Open Thermal Viewer

An open-source Android app for the **Thermal Master P3** USB-C thermal camera: live image, real measurements, no
account, no ads, no internet access.

> **Compatibility: Thermal Master P3 only** (USB ID `3474:45a2`, 256 × 192). No other camera is supported or tested.
>
> Unofficial project, not affiliated with or endorsed by Thermal Master.

<p align="center"><img src="docs/images/portrait.png" alt="Live view with spots and an area, palette picker, options" width="820"></p>

<table>
<tr>
<td width="34%"><img src="docs/images/example-monitor.png" alt="Thermal photo of an HP monitor saved with the app"></td>
<td><img src="docs/images/landscape.png" alt="Phone held sideways with manual temperature range"></td>
</tr>
<tr>
<td>Photo saved with the app: a warm HP monitor.</td>
<td>Held sideways, the layout stays put and only the texts turn.</td>
</tr>
</table>

<sub>The interface pictures are rendered on a PC from recorded P3 sensor data (<code>preview.sh</code>); the
monitor photo comes from a real phone and camera.</sub>

## Features

- **Measure:** up to 6 spots (tap) and 4 areas with min, max and average (drag), hottest and coldest point, difference
  between spot 1 and 2
- **Temperature range:** automatic with a configurable minimum span, or manual with sliders and number entry
- **Steady readings:** motion-adaptive noise filter, spots averaged over 3 × 3 pixels
- **Emissivity** and reflected temperature correction
- **10 palettes:** Iron, Rainbow, Rainbow HC, Arctic, Lava, Blue-red, Hot metal, Amber, White hot, Black hot
- **Photo** as annotated PNG, optionally with a CSV of every pixel temperature
- **Gallery and evaluation:** every photo carries its raw sensor data, so you can move spots and areas or change palette,
  range and emissivity later
- **Max hold:** shows the highest temperature each pixel has reached
- **Video:** press and hold the photo button to record the annotated image as MP4
- Freeze, up to 8× zoom, manual shutter calibration, IR overlay, °C / °F
- English and German, chosen by the phone language

## Install

Requires Android 10 or newer and a phone with USB host (OTG) support.

1. Download the APK from the Releases page, or [build it yourself](#build).
2. Allow your browser or file manager to install unknown apps, then open the APK.
3. Plug in the P3 and allow USB access. The image appears after three to four seconds.

If the image is rotated, set **Options → Camera mounting angle**. If nothing appears, check that OTG is enabled, then
open **Options → Diagnostics → Copy text** and attach the text to an issue. It contains the camera's serial number, so
remove that line first.

## Usage

| Action | Result |
|---|---|
| Tap the image | Add a spot; tap it again to remove it |
| Drag across the image | Add an area; drag inside to move, at a corner to resize, tap its label to remove |
| Two fingers | Zoom and pan |
| Tap **Photo/Video** | Save a photo |
| Hold **Photo/Video** | Start a video; tap **Stop** to finish |
| Hold **Hold** | Max hold on or off; tap its label in the image to restart |
| **Gallery** | Open saved photos and videos, tap a photo to evaluate it |
| Tap **Auto / Manual** | Switch the temperature range mode |
| Drag the handles or tap a number below the scale | Set the manual limits |

Photos are saved to `Pictures/OpenThermalViewer`, videos to `Movies/OpenThermalViewer`, CSV files to
`Download/OpenThermalViewer`.

**Raw data in photos.** The PNG is an ordinary picture for every other program. The raw data sits in a private `thRm`
chunk inside the file. Copying the file keeps it, but messengers and image editors usually strip it. Saving an evaluation
replaces the picture and keeps the raw data. The gallery lists only photos taken by the current installation of the app.

**Automatic calibration.** The camera closes its shutter about every 90 seconds, which clicks and freezes the image for a
moment. You can switch this off under **Options**, for example for a video. Readings drift while it is off, so press
**Shutter** now and then. The app shows a reminder and turns it back on when you close the app or unplug the camera. The
command is known from the vendor library but not yet verified on every firmware; the app tells you whether the camera
confirmed it.

## Accuracy

- This is not a calibrated instrument. Do not rely on it for safety-critical decisions.
- Shiny metal reads wrong unless the emissivity is set correctly; warm metal usually reads far too low. The default
  is 0.95.
- **The 550 °C range is an estimate.** Its conversion was derived from one camera and one scene between 22 and 38 °C;
  anything hotter is extrapolated. The app shows a warning in this mode. Reference measurements are very welcome.

## Build

**Android Studio:** open the folder and run the `app` configuration. The repository has no Gradle wrapper, and the
Gradle files have not been tested yet; the published APKs are built with `build.sh`.

**Command line, without Android Studio** (Debian/Ubuntu):

```bash
sudo apt install openjdk-21-jdk-headless aapt apksigner zipalign dalvik-exchange libandroid-23-java
./build.sh
```

**Tests** (JDK only):

```bash
./test.sh                       # protocol, frame assembly, radiometry, noise filter
./preview.sh Roboto.ttf en      # renders the UI to build/ui_*.png and checks the gestures
python3 docs/frame.py           # puts those pictures into the phone frame used in this README
```

## How it works

The P3 is not a standard webcam. It uses vendor-specific commands over USB control transfers and sends 25 frames per
second, each holding an IR brightness image and a 16-bit temperature image in 1/64 kelvin.

```
core/Protocol         18-byte commands and CRC16
core/FrameAssembler   bulk packets -> frames, resynchronisation
core/CameraSession    start sequence, read loop, commands, automatic restart
core/Analysis         raw -> °C, noise filter, max hold, emissivity, colour image
core/Capture          raw data and evaluation inside the PNG
AndroidUsbPort        Android USB host API
ThermalView           image, measurements, scale, gestures, export
VideoRecorder         MP4 recording
GalleryView           saved photos and videos
PanelView             palettes, options, keypad, diagnostics
```

`core` has no Android dependency, so it can be tested on a PC against a simulated camera.

## Credits

This app builds on the work of others who documented the camera:

- [ferrolho/thermal-master-viewer](https://github.com/ferrolho/thermal-master-viewer) (Apache-2.0): browser viewer this
  app was ported from
- [jvdillon/p3-ir-camera](https://github.com/jvdillon/p3-ir-camera) (Apache-2.0): protocol notes and the sample frames
  used in the tests
- [xaionaro-go/thermalmaster](https://github.com/xaionaro-go/thermalmaster): reverse-engineering notes

## Licence

[Apache-2.0](LICENSE), see also [NOTICE](NOTICE). "Thermal Master" is a trademark of its owner and is used here only to
name the compatible hardware.
