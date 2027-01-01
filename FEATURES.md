# PerfectShot features

My phone: OnePlus 7T, Android 12.

Statuses: Not started / Partly working / Working / Working (software) / Unsupported on my phone / Blocked. "Partly working" is an addition to the original list, so that half-built features aren't shown as finished or as missing.

"Working" means it passed on a virtual phone. Real-phone results are added after each test.


## A. Main screen

| ID | Feature | Status | Notes |
|---|---|---|---|
| A1 | Live preview | Working |  |
| A2 | Photo / video switch, mode selector | Partly working | Photo and Video; other modes are added as they are built |
| A3 | Shutter / record button | Working |  |
| A4 | Front / rear switch | Working |  |
| A5 | Zoom buttons and pinch | Working | Shows only this phone's real lenses, plus digital steps up to twice the best lens |
| A6 | Flash control | Working | Auto, on, off |
| A7 | Gallery thumbnail | Working | Also finds the last shot after a restart |
| A8 | Shortcuts | Working | Settings, AI Assistant and Pro Mode |
| A9 | Quick exposure, focus, white balance | Working | Checked against what the camera reports |
| A10 | Portrait and landscape layouts | Working | Buttons, panels and photos turn with the phone; the scene and mode labels stay put |

## B. Two interfaces

| ID | Feature | Status | Notes |
|---|---|---|---|
| B1 | Simple Mode | Working |  |
| B2 | Professional Mode | Working | Photo, video and sound controls |
| B3 | One-tap switching | Working | Hand-set values wait for the next visit |

## C. Photo modes

| ID | Feature | Status | Notes |
|---|---|---|---|
| C1 | Auto Photo | Working | Recognises scenes, sets the camera, and can take the photo itself when the subject is still and eyes are open |
| C2 | Pro / Manual | Working | Photos |
| C3 | Portrait | Not started |  |
| C4 | Night | Not started | The phone offers apps no maker's night mode, so the app will merge several photos itself (stage 5) |
| C5 | Panorama | Not started |  |
| C6 | Macro | Not started | Ultra-wide macro lens is not offered to apps; the main lens focuses down to about 8 cm |
| C7 | High Resolution | Unsupported on my phone | Largest photo offered to apps: 12 MP rear, 16 MP front |
| C8 | HDR | Not started | The phone offers apps no maker's HDR mode, so the app will merge several photos itself (stage 5) |
| C9 | Long Exposure | Partly working | Real exposures up to 30 s in Pro Mode; no frame stacking beyond that |
| C10 | Burst | Not started |  |
| C11 | Food | Partly working | Recognised and framed; no food look |
| C12 | Document Scanner | Not started | Pages are recognised only |
| C13 | Action | Not started |  |
| C14 | Dual Camera | Unsupported on my phone | The phone cannot run front and rear cameras together |

## D. Exposure

| ID | Feature | Status | Notes |
|---|---|---|---|
| D1 | ISO | Working | Checked against the camera and the saved photo |
| D2 | Shutter speed | Working | Checked against the camera and the saved photo; the live view shows an estimate below 1/15 s |
| D3 | Aperture | Unsupported on my phone | Fixed at f/1.65 rear and f/2.0 front; shown in the Metering panel |
| D4 | Exposure compensation | Working | Slider, checked against the camera |
| D5 | AE lock | Working | Holds the exact ISO and shutter in use |
| D6 | Metering modes | Working | Subject, matrix, centre and spot |
| D7 | Highlights and shadows | Working (software) | Highlight and shadow sliders in the Look panel; same in the live view and the photo |

## E. Focus

| ID | Feature | Status | Notes |
|---|---|---|---|
| E1 | Autofocus single / continuous | Working | Rear only; the front lens has fixed focus |
| E2 | Manual focus | Working | Rear only, down to about 8 cm; the front lens has fixed focus |
| E3 | Touch to focus | Working |  |
| E4 | Focus lock | Working | Checked against the camera |
| E5 | Macro focus | Working | Rear only |
| E6 | Face detection | Working |  |
| E7 | Eye detection | Working (software) | Focuses on the eye nearest the camera and marks it with a small circle; needs a fairly large face |
| E8 | Subject tracking | Working | Follows the subject in photos, and in Professional and Cinematic video after you tap it |
| E9 | Focus peaking | Working (software) | Red edges, two strengths; on screen only |

## F. White balance and colour

| ID | Feature | Status | Notes |
|---|---|---|---|
| F1 | Auto white balance | Working | The phone's own |
| F2 | Presets | Working | Checked against the camera; presets a lens lacks are greyed out |
| F3 | Kelvin | Working | 2000 to 10000 K, using the lens maker's own colour calibration |
| F4 | Tint | Working | Together with Kelvin |
| F5 | Saturation, contrast, sharpness | Working (software) | Same in the live view and the photo; RAW files are left alone |
| F6 | Colour profiles | Working (software) | Eight profiles, including Flat |
| F7 | Monochrome | Working (software) | Two mono profiles |

## G. Tools and guides

| ID | Feature | Status | Notes |
|---|---|---|---|
| G1 | Histogram | Working | The camera's own picture, before any look |
| G2 | Zebra | Working | Adjustable from 60 to 100% |
| G3 | Clipping warnings | Working | Pink for lost highlights, blue for lost shadows |
| G4 | Exposure meter | Working | The app's own measurement |
| G5 | Grids | Working |  |
| G6 | Centre marker | Working |  |
| G7 | Symmetry guide | Working |  |
| G8 | Horizon level | Working |  |
| G9 | Subject tracking frame | Working |  |
| G10 | Composition suggestions | Working (software) | Cut off, off balance, too much space above, too small, leaning, grid |
| G11 | Automatic framing | Working (software) | An arrow shows which way to point; automatic zoom does the cropping |

## H. Image quality

| ID | Feature | Status | Notes |
|---|---|---|---|
| H1 | All resolutions | Working | Full 4:3 sizes; up to 12 MP rear and 16 MP front |
| H2 | Aspect ratios | Working | 4:3 by default |
| H3 | Formats | Working | JPEG, HEIC (converted in software), RAW, RAW + JPEG |
| H4 | HDR optimisation | Partly working | Protects bright skies and backlit faces |
| H5 | Noise reduction | Not started | The phone's default only |
| H6 | Sharpening | Partly working | Sharpness slider in the Look panel; more in stage 5 |
| H7 | Lens correction | Not started | Not in the camera; would be software |
| H8 | AI enhancement | Not started |  |

## I. Video

| ID | Feature | Status | Notes |
|---|---|---|---|
| I1 | Resolutions | Working | 720p, 1080p and 4K rear; 720p and 1080p front; 2K and 8K not offered. 4K could not be tried on the virtual phone |
| I2 | Frame rates | Partly working | 30, plus 24 and 25 where the camera can hold them; 50, 60 and 120 not offered; 240 and 480 only as slow motion, which needs a check on the real phone |
| I3 | Valid combinations only | Working | Greyed out with the reason, for each lens |
| I4 | Manual video controls | Working | Also while recording |
| I5 | Bitrate and codec | Partly working | H.264 checked in saved files, with three quality levels; HEVC needs a check on the real phone; no AV1 encoder |
| I6 | HDR video | Unsupported on my phone | Needs Android 13 or later |
| I7 | Log recording | Not started | Not expected on this phone |
| I8 | Flat profile | Working (software) | The Flat colour profile, in the recording too; not called Log |
| I9 | Video modes | Partly working | All eight modes. Slow motion and Super slow need a check on the real phone; generated frames are not used. Cinematic background blur comes in stage 6 with portraits |
| I10 | Pause, timer, safe saving | Working | Pause, timer, time left, and safe saving when storage, battery or heat is critical |

## J. Stabilisation

| ID | Feature | Status | Notes |
|---|---|---|---|
| J1 | Optical | Partly working | Built, rear only; needs a check on the real phone |
| J2 | Electronic | Partly working | Built, both cameras; needs a check on the real phone |
| J3 | Hybrid | Partly working | Built, rear only; needs a check on the real phone |
| J4 | Action | Working (software) | Action mode, up to 1080p. More than halved a real sway of the virtual phone; trims the edges |
| J5 | Horizon lock | Working (software) | Horizon lock, up to about 25 degrees; trims the edges a lot |
| J6 | Photo anti-shake | Partly working | Waits up to a third of a second for a calmer hand in dim light, and asks for optical stabilisation; needs a check on the real phone |
| J7 | Tripod detection | Partly working | A resting phone is noticed. The longer exposure in the dark needs a check on the real phone |

## K. Audio

| ID | Feature | Status | Notes |
|---|---|---|---|
| K1 | Built-in microphone choice | Working (software) | Records either side of the stereo sound alone; on phones with two mics each side is one mic |
| K2 | External microphones | Partly working | Wired, USB and Bluetooth are built; each needs a check with a real microphone |
| K3 | Stereo / mono | Working | Checked in saved files |
| K4 | Audio zoom | Working (software) | Follow zoom: brings sound from ahead closer and narrows the stereo. An effect, not a true directional microphone |
| K5 | Wind noise reduction | Working (software) | Cuts deep rumble, two strengths |
| K6 | Noise reduction | Working (software) | Lowers steady noise such as fans, two strengths |
| K7 | Voice enhancement | Working (software) | Clear voice: lifts speech and evens out its loudness |
| K8 | Level meter and gain | Working | Level meter before and during recording; gain from -12 to +24 dB with overload protection. To change gain while recording, start with an effect on |
| K9 | Spatial audio | Unsupported on my phone | Needs four or more microphone channels; the phone offers apps two |

## L. Portrait

| ID | Feature | Status | Notes |
|---|---|---|---|
| L1 | Background blur | Not started |  |
| L2 | Depth control | Not started |  |
| L3 | Subject separation | Not started |  |
| L4 | Lighting effects | Not started |  |
| L5 | Face retouching | Not started | Will be off by default |
| L6 | Background replacement | Not started |  |

## M. Flash and light

| ID | Feature | Status | Notes |
|---|---|---|---|
| M1 | Flash auto / on / off | Working |  |
| M2 | Torch | Working | On and off; brightness needs Android 13 |
| M3 | Red-eye reduction | Working (software) | Shines the light before the flash so pupils shrink |
| M4 | Screen flash | Working | For a front camera without a flash |
| M5 | Flash exposure | Unsupported on my phone | Needs Android 15 |

## N. AI assistant

| ID | Feature | Status | Notes |
|---|---|---|---|
| N1 | Analyse the preview | Working |  |
| N2 | Identify the scene | Working (software) | Person, group, pet, food, document, landscape, architecture, product, low light and action. Action is measured from real movement |
| N3 | Detect lighting | Working (software) | Bright, even, low, from behind, mixed and golden. Mixed and golden light are best guesses |
| N4 | Detect subjects and faces | Working |  |
| N5 | Recommend ISO, shutter, WB | Working | Calculated from the measured light and this lens's limits |
| N6 | Recommend focus | Working | Continuous or single, and a warning when too close |
| N7 | Suggest lens and zoom | Working | This phone offers apps one rear lens, so it suggests digital steps up to 2x |
| N8 | Composition suggestions | Working (software) | Same suggestions as G10 |
| N9 | Exposure warnings | Working | Warns; with settings made by hand it offers Return to Auto instead of changing them |
| N10 | Cinematic video settings | Working | Offers Cinematic in bright light and Low-Light Video in the dark |
| N11 | Recommend from intention | Working (software) | Nine goals, as buttons or typed. Typing matches key words on the phone; it does not understand free speech |
| N12 | Explain in one sentence | Working |  |
| N13 | One-tap presets | Working | All twelve, with what changed, what was not possible, and Undo. Background blur waits for stage 6 |

## O. Settings

| ID | Feature | Status | Notes |
|---|---|---|---|
| O1 | Save settings | Working | Can be switched off |
| O2 | Shutter sound | Not started |  |
| O3 | Location tagging | Not started |  |
| O4 | Watermark | Not started |  |
| O5 | Date stamp | Not started |  |
| O6 | Quick launch | Not started |  |
| O7 | Volume buttons | Not started |  |
| O8 | Storage location | Not started |  |
| O9 | Defaults | Not started |  |
| O10 | Orientation | Not started |  |
| O11 | Keep screen awake | Partly working | Always on; no switch |
| O12 | Reset | Working |  |

## P. Reliability

| ID | Feature | Status | Notes |
|---|---|---|---|
| P1 | Permissions | Working |  |
| P2 | Error recovery | Partly working | Busy camera, full storage, leaving the app and a Try again button; phone calls untested |
| P3 | Smooth, no crashes | Partly working | Restart stress test passes on a virtual phone |
| P4 | Respond to heat | Partly working | Slows, then pauses scene analysis; stops recording if very hot. No frame-rate step yet |
| P5 | Release camera and sensors | Working |  |

## Stage 2 split

Stage 2 was built in two parts, both finished. 2A: Professional Mode, exposure, focus, white balance, guides, sizes, RAW. 2B: D7, E9, F5-F7, G1-G3 and HEIC.

## Stage 3 split

3A: sizes, frame rates, codec, quality, stabilisation, manual controls, looks and pause in video. 3B: audio (K). 3C: special video modes, action, horizon lock, anti-shake photos and tripod detection (I9, J4-J7).

Sound effects (K1, K4-K7, gain) were accurate in saved files, but on the slow virtual phone they could lose the last few seconds of sound; the app then says so. Whether my phone keeps up needs a check. With every effect off, Pro could still lose the end of the sound there, though Simple Mode did not; the app now compares the lengths after saving and says so.

Sound processing needs CameraX 1.8.0-alpha01, a test version, chosen by me on 25 December 2026. Move to the stable 1.8 when it is out. Picking an external microphone uses a CameraX setting meant for its own use; check it at each update.

In Pro video, zebra, clipping and peaking are drawn on a separate, coarser screen layer, so that they are never recorded.

## Earlier plan

Phases 1 and 2 of the first plan are built. Phases 3 and 4 were never started; their features are now:

- Live score, tips and auto-capture: stage 4 (C1, N)
- Burst and choosing the best frame: stage 5 (C10)
- Enhancement: stage 5 (H8)
- Result screen (best photo, compare with the original, other burst frames): stage 5

## Before sharing the app with anyone

The signing key in this project is a test key, and it is public. Replace it with a private one, kept in GitHub's secrets, before anyone else installs the app.
