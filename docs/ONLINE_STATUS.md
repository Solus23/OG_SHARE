# Online Features: What Works and What Was Tested

> Checked on 2026-12-24. "Tested" means an automated test in this repository passes. **No online feature has been used on a real phone, over a real network or on a deployed server yet.**

## 1. Features

| Feature | Android | Browser | Server |
| --- | --- | --- | --- |
| Device sign-in with its own key | Tested | Tested | Tested |
| Link, QR, room code and 8-digit invitations | Tested | Tested | Tested |
| End-to-end encryption, identity check, replay and tampering protection | Tested | Tested | Never has the keys |
| Encrypted relay | Tested | Tested | Tested |
| Direct connection (WebRTC) | **Implemented, not tested** | Tested on one machine | Tested |
| Pause, resume, cancel, recovery after a dropped connection | Tested | Tested | Not involved |
| Return to the session after the page is reloaded | Not available after an app restart | Tested | Tested |
| Drag and drop of files and folders, several files saved at once | Not applicable | Tested | Not involved |
| Measured speed, progress and time left | Implemented | Tested | Not involved |
| Share Rooms, up to 16 devices | Implemented | Tested with 3 | Tested |
| Saved devices and direct invitations | Implemented | Tested | Tested |
| Remote file access | Tested | Tested | Not involved |
| Background transfer and notifications | Implemented, not tested | Tab must stay open | Not involved |
| Transfer history | Implemented | Tested | Tested |

Android tests run the app's protocol code on the JVM against the browser library and a real server. They do not use the phone's network stack, Keystore or WebRTC library.

## 2. Validation matrix

| Scenario | Result |
| --- | --- |
| Android to browser over relay, both directions, with interruption | Tested on the JVM |
| Android to Android | Protocol tested on the JVM over relay; no devices |
| Chrome to Chrome, direct and over relay | Tested |
| Firefox to Firefox | Page tested in CI, except drag and drop |
| Safari | Page tested in CI with WebKit on Linux, Safari's engine, except drag and drop. Not tested on a Mac or iPhone |
| Different browsers with each other, Edge | Not tested |
| Android to iOS, Windows, macOS or Linux app | **Blocked online**: those apps share only on the local network. For online sharing, open the browser version on those devices |
| Home, mobile and office networks | Not tested; needs a deployed server |
| Large files | 100 MB in Chrome. **Larger files not tested** (section 5) |
| Concurrent sessions and limits | Limits tested; no load test |
| Server restart, wrong codes, forged or replayed sign-in, swapped identity | Tested |
| Server on Cloudflare's runtime | All server, transfer and Chrome tests pass locally |
| Deployment on a real Cloudflare account | **Blocked** until a free account is connected ([DEPLOYMENT.md](DEPLOYMENT.md)) |

On one two-core machine, 104.9 MB between two Chrome windows averaged 13.8 MB/s direct and 13.5 MB/s over relay. This is not a network speed.

## 3. Known limits

- The online feature is separate from the offline engine. A transfer cannot move from Wi-Fi to online halfway.
- Browsers keep received files in browser storage until they are saved, so free space there limits file size. Closing the tab stops the transfer.
- Reloading the page returns to the session but not to unfinished or unsaved files (section 4).
- Received names longer than 180 characters or 200 bytes are shortened. The Android app and the browser keep the extension, and the Android app adds a short code so that similar names stay different. The desktop, iPhone and iPad apps cut at 180 characters without keeping it.
- "Save to folder" appears only in Chrome and Edge. Browsers without writable private storage, such as older Safari versions, keep received files in memory, at most 512 MB at a time.
- The page has no QR scanner of its own. Scan the code with the phone's camera app.
- A device can use the online page in one tab at a time. The newest tab takes over.
- Android 15 and newer limit background data transfer to six hours a day.
- On Android 13 and newer, notifications appear only after they are allowed in **Settings > Access Center**.
- The free server relays at most 5 GB a day in total, for 6 pairs of devices at once. Direct transfers have no such limit.
- A session can send 2 GB through the relay (`RELAY_SESSION_QUOTA_MB`). Larger files need a direct connection or a higher limit.
- The WebRTC library is about 49 MB for all processor types; the debug APK in CI is about 47 MB. Splitting the APK by processor would shrink it.
- The app includes WebRTC's license text (`assets/licenses/WEBRTC.md`) from the library's own repository, which reportedly dates from an older version. Regenerate it before a store release, and link it from the app.

## 4. What a page reload keeps

| | After reloading the online page |
| --- | --- |
| Session, open invitation and verified devices | Kept, in the same tab, while the session has not expired |
| Files this page was sending | Must be chosen again. The page may not read them again by itself. The other device marks them as failed 10 seconds after it reconnects |
| Files this page was receiving | Offered again by the sender. Accept them again; they start from the beginning |
| Received files that were not saved | Lost. Files already saved, or written with "Save to folder", stay |
| Files offered for browsing | Sharing stops until it is turned on again |

The page asks the browser to warn before leaving while a transfer runs or a received file is unsaved. Browsers may skip that warning, and phones can close a background tab without one, so save files as soon as they arrive. A closed tab cannot return to its session.

## 5. Still to test before a public release

None of this can be replaced by the automated tests. Record device, system version, browser, network, route shown (direct or relayed), file size and result for each run.

**Large files.** The largest file tested so far is 100 MB in Chrome on one machine. Test 500 MB, 1 GB, 2 GB and 5 GB. Compare the SHA-256 of the original and the received file.

| Case | Expected |
| --- | --- |
| Each size over a direct connection, both directions | Arrives intact; memory use does not grow with the file size |
| Over the relay, below and above 2 GB | Above 2 GB it stops at the session limit with a clear message |
| Larger than the free browser storage or phone storage | Refused with a clear message, and no partial file is left behind |
| Browser without private disk storage, above 512 MB | Refused, with a clear message |
| Connection lost at about 50% | Continues, and only missing parts are sent again |

**Real devices.** Needs the deployed server.

| Device | Check |
| --- | --- |
| Two Android phones, one with Android 13 or newer and one older | Section 6, including direct connections, notifications, a locked screen and background transfer |
| Android phone | Receive files with names of 100 characters in Hindi or Bengali; they keep their extension and open |
| iPhone and Mac with Safari | Send, receive and save on both; "Save" on iPhone stores the file in Files; switching apps for a minute and returning |
| Windows PC with Chrome, Edge and Firefox | Send, receive, "Save to folder", drag and drop, and transfers between different browsers |
| Home Wi-Fi, mobile data and an office or college network | Whether the route is direct or relayed, and the speed |

## 6. Test it on two phones

1. Install the debug APK from the Android CI run on both phones. Put one on Wi-Fi and one on mobile data.
2. Under **Sharing > Online Mode**, enter the server address and turn it on.
3. Create an invitation on one phone and scan it with the other phone's camera app, or type the code. The website opens and offers to continue in the app.
4. Send a file. The screen shows whether the connection is direct or relayed.
5. Turn off mobile data halfway, then on again. The transfer should continue from where it stopped.
6. Repeat with relay turned off, and with a file larger than 1 GB.
