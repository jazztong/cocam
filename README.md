# Co Cam

An Android camera that tells you where to stand and how to hold the phone when you photograph other people.

Point it at someone and it gives one instruction at a time, such as "Take 2 steps back" or "Lower the phone about 40 cm". When everything lines up, the frame turns green and the phone buzzes.

Built for the Honor Magic V5, folded and unfolded. It should run on any phone with Android 10 or later.

<p>
  <img src="https://raw.githubusercontent.com/jazztong/cocam/screenshots/cover_full_body.png" height="420" alt="Folded: take 2 steps back">
  <img src="https://raw.githubusercontent.com/jazztong/cocam/screenshots/inner_half_body.png" height="420" alt="Unfolded: take 1 step back">
</p>

## What it checks

| Check | How |
| --- | --- |
| Distance | The size of the person's torso and the lens give the distance in metres, and so the number of steps. If a shot would need you too close, where faces look stretched, it asks for more zoom. |
| Height | The horizon, known from the phone's tilt, crosses the person at the height of the lens. Aim for the waist for a full body, the chest for a half body and the eyes for a close-up. |
| Level | The gravity sensor. |
| Aim | The person against the dashed outline. "Off-centre" puts them on a third, with space on the side they look at. |
| Light | The face compared with the whole scene. This is a tip and never holds up the shot. |

Distances assume average adult proportions, so treat steps and centimetres as estimates. They will be off for children.

Two or more faces of similar size are framed as a group. "Voice" reads the instructions aloud. "Auto shutter" takes the photo once everything is green.

## Privacy

Pictures are analysed on the phone and saved to `DCIM/CoCam`. The app never uploads them. Google's ML Kit library may send [usage metrics](https://developers.google.com/ml-kit/android-data-disclosure) about itself.

## Install

On the phone, open the [latest release](https://github.com/jazztong/cocam/releases/latest), download `cocam.apk` and open it. Allow installs from that source when asked.

The APK is signed with the debug key in this repository, so anyone can sign an update to it. Only install builds from here, and use a private key before publishing to a store.

## Build

```sh
./gradlew :coach:test               # coaching rules, no device needed
./gradlew :app:assembleRelease      # APK
./gradlew :app:connectedAndroidTest # detection and screens, on a device or emulator
```

`coach/` holds the coaching rules in plain Kotlin. `app/` holds the camera, detection and screens.

The test photo is NASA's portrait of Eileen Collins, in the public domain.
