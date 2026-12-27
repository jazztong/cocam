# Co Cam

An Android camera that tells you where to stand and how to hold the phone when you photograph other people.

Point it at a place. It recognises the kind of scene, decides how to frame the shot, and draws a figure where the person should stand, in the pose to copy. Then it gives one instruction at a time, such as "Take 2 steps back", "Lower the phone about 40 cm" or "Ask them to raise the arm on the left". When everything lines up, the frame turns green and the phone buzzes.

"Start guiding" does the same on top of the phone's own camera app, so you keep its lenses and processing. This is the smart guide. It reads a live copy of the screen, which Android asks you to allow each time. It works with the phone held upright or sideways. The bar shows one thing to do and why; everything else is in its menu. A box marks the best framing while it differs from the picture; move until it fills the picture. The guide stops by itself when no camera was open for five minutes.

The `cocam-control` build can also choose the mode and zoom in the camera app for you. That needs Accessibility access, the only way Android lets one app tap in another. It is turned on under "Set up" on the first screen. Without it, the guide says which mode to switch to. It finds the controls by their English names, looks at camera apps only, and leaves the camera alone in other modes such as video.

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
| Aim | The person against the figure, which stands on the calmer side of the background for wide shots and in the middle for faces. |
| Pose | Each arm and leg against the figure. Either way round counts, and limbs that cannot be seen are not judged. "Next pose" picks another one, or none. |
| Light | The face compared with the whole scene. This is a tip and never holds up the shot. |

Distances assume average adult proportions, so treat steps and centimetres as estimates. They will be off for children.

## How it plans the shot

| Scene | Framing | First pose |
| --- | --- | --- |
| Scenery | Whole person, small, with the view | Walking |
| City | Full body | Hands in pockets |
| Garden | Half body | Hand on hip |
| Indoors | Half body | Arms crossed |
| Meal | Half body, centred | Hand near the chin |

These are common portrait conventions written as rules in `Director.kt` and `Pose.kt`. No model was trained on photographs.

With nobody in view, it frames the place itself: level, with the horizon on a third of the picture. In a room the phone stays upright so that the walls do not lean, and food, flowers and pets go in the middle from a step back. When it is dark, it asks for night mode. ChatGPT can also pick the main sight, and the box then stays on it as you turn. When someone walks in, it coaches the portrait. To see where they should stand before that, choose a shot under "More".

Someone who sits, crouches or sits on the ground is recognised by their legs. They are framed down to the feet, or from head to waist when a table hides them, taken from the height of their chest. The pose is one that they can take right there, such as "Ask them to sit on the front edge, back straight" or "Ask them to put one knee up and rest an arm on it", and it is shown beside the instruction, not drawn over them. Someone who leans is left leaning, with poses for that under "Next pose". When a child stands beside an adult, the app asks the adult to go down and the photographer too.

Everyone who belongs to the picture is found, also from behind, half hidden or beside an adult, and the box shows the framing that fits all of them. Passers-by do not count. The app also sees who of them sits, stands, crouches or is a child, and suggests how to come together, with a small drawing: a child on the lap, the standing ones behind those who sit, the grown-ups down beside the child, a carried child cheek to cheek, two rows for a larger group, or close together on the ground. "Next pose" shows another one, and once asked, they are left as they are. When a small group turns away, the app asks you to walk around until their faces show.

Someone who looks away from the camera, busy with something, is left as they are, with more space on the side they look to. When they sit, they are asked to sit up and look towards the light.

Two or more faces of similar size are framed as a group. The shot type, "Voice" and "Auto shutter" are under "More". "Voice" reads the instructions aloud. "Auto shutter" takes the photo once everything is green.

## The best shot in the corner

A small picture in the corner of the camera shows the photo to aim for, and is drawn again when the view or the plan changes. Tap it to make it large, so you can hold it up for everyone. "Best shot picture" hides it, on the smart guide too.

It takes what the camera sees, frames it the best way and draws a sample person in the suggested pose where yours should stand. Anyone already in the picture is smoothed over. A place, a group or someone who looks best left alone is only framed. The phone draws it by itself in a moment, so it is an illustration and not a real photo. On the smart guide the lines disappear for half a second each time, to get a clean look at the scene.

## Shot score

The number from 1 to 10 says how good the photo would be now, so you see every correction pay off. It comes from the same checks as the instructions: distance, height, level, aim, pose and light. [NIMA](https://github.com/idealo/image-quality-assessment), a ready-made model that rates photos, was tried for this. On 21 photos it noticed blur and harsh light, but cutting away 40% of the picture lowered its rating in only 50 of 84 tries.

## ChatGPT, optional

"Connect ChatGPT" signs you in through your browser with [Sign in with ChatGPT](https://developers.openai.com/siwc/token-sharing-open-source) and uses your own plan, so no API key is needed. "Ask ChatGPT" then sends one small copy of the picture and gets back a plan: the framing, where to stand, the poses and a tip. The live guidance towards that plan still runs on the phone. OpenAI decides which plans can be used this way.

A line on the camera and on the smart guide says what ChatGPT is doing: looking or drawing with the seconds, done or failed. Tap it after a failure to see the reason. When there is no news, the line is not there.

### Real pictures of the best shot

With a paid ChatGPT plan, "Ask ChatGPT" can also make the picture in the corner from what the camera sees. It takes a minute or two and counts towards your plan. It is marked "ChatGPT" and stays until you hide it or ask again. If it fails, Co Cam says why and the quick picture stays.

OpenAI makes pictures on your plan only through its own [Codex](https://github.com/openai/codex) program, so an unchanged copy of it is part of the app, and makes the app more than twice as large. This takes a second sign-in, which opens by itself after the one above. "Set up pictures" under "ChatGPT" opens it again. Codex runs only while you sign in or wait for a picture. It has no access to commands or plugins, and Co Cam lets it connect to OpenAI only.

## Privacy

Without ChatGPT, everything runs on the phone. With it, a picture goes to OpenAI only when you tap "Ask ChatGPT". The sign-in is stored encrypted on the phone and "Disconnect" removes it. Codex keeps its own sign-in in the private storage of the app, not encrypted, and "Remove pictures" deletes it. Pictures made by ChatGPT are not saved.

Pictures are saved to `DCIM/CoCam`. The smart guide reads the screen only while it runs, and keeps nothing unless the debug mode is on. Google's ML Kit library may send [usage metrics](https://developers.google.com/ml-kit/android-data-disclosure) about itself.

### Battery

The guide looks at the picture five times a second while the view changes, and about once a second while it stays the same. It looks even less often when the phone reports that it is getting warm, or saves its battery. When you leave the camera for another app, the guide hides and stops looking, and it comes back with the camera. After five minutes without a camera it stops.

### Debug mode

"Debug mode" on the first screen is for finding out why the guide was wrong. While it is on, Co Cam keeps the last 20 small pictures of what the camera saw, the advice, your settings, what ChatGPT answered, and the buttons it found in your camera app. "Send report" puts them in one PDF in Downloads and lets you choose where to send it. Nothing is sent by itself. Sign-in codes and e-mail addresses are left out, but the pictures are not, so look through the PDF first and do not attach it to a public issue. Turning the debug mode off deletes what was kept, but not the PDFs in Downloads.

## Install

On the phone, open the [latest release](https://github.com/jazztong/cocam/releases/latest), download `cocam-` with the version, such as `cocam-0.1.25.apk`, and open it. Allow installs from that source when asked.

`cocam-control-` with the version is the same app with camera control. Google Play Protect blocks downloaded apps that ask for Accessibility access [in some countries](https://developers.google.com/android/play-protect/warning-dev-guidance). Each installs over the other, so you can switch.

The APK is signed with the debug key in this repository, so anyone can sign an update to it. Only install builds from here, and use a private key before publishing to a store.

## Build

```sh
tools/sample-photos.sh              # photos of real places and people for the device tests
./gradlew :coach:test :cloud:test   # coaching rules and ChatGPT, no device needed
./gradlew :app:assembleRelease      # APK, downloads Codex from npm
./gradlew :app:connectedControlDebugAndroidTest # detection and screens, on a device or emulator
```

`coach/` holds the coaching rules and `cloud/` the ChatGPT connection, both in plain Kotlin. `app/` holds the camera, detection and screens.

The test photo is NASA's portrait of Eileen Collins, in the public domain.

## Licence

[MIT](LICENSE). The detector of people, [EfficientDet-Lite2](https://github.com/google-coral/test_data), and the [BlazePose](https://github.com/google-ai-edge/mediapipe) models that see how each of them stands are by Google under the [Apache License 2.0](app/src/main/assets/people/LICENSE). Codex, inside the APK, is by OpenAI under the [Apache License 2.0](app/src/main/assets/codex/LICENSE).
