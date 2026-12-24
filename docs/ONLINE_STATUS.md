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
| Large files | 100 MB in Chrome. Larger files not tested |
| Concurrent sessions and limits | Limits tested; no load test |
| Server restart, wrong codes, forged or replayed sign-in, swapped identity | Tested |
| Server on Cloudflare's runtime | All server, transfer and Chrome tests pass locally |
| Deployment on a real Cloudflare account | **Blocked** until a free account is connected ([DEPLOYMENT.md](DEPLOYMENT.md)) |

On one two-core machine, 104.9 MB between two Chrome windows averaged 13.8 MB/s direct and 13.5 MB/s over relay. This is not a network speed.

## 3. Known limits

- The online feature is separate from the offline engine. A transfer cannot move from Wi-Fi to online halfway.
- Browsers keep received files in browser storage until they are saved, so free space there limits file size. Closing the tab stops the transfer.
- After a reload the page returns to its session, but files it was sending must be chosen again and unsaved received files are gone. The browser warns first.
- "Save to folder" appears only in Chrome and Edge. Browsers without writable private storage, such as older Safari versions, keep received files in memory, at most 512 MB at a time.
- The page has no QR scanner of its own. Scan the code with the phone's camera app.
- A device can use the online page in one tab at a time. The newest tab takes over.
- Android 15 and newer limit background data transfer to six hours a day.
- On Android 13 and newer, notifications appear only after they are allowed in **Settings > Access Center**.
- The free server relays at most 5 GB a day in total, for 6 pairs of devices at once. Direct transfers have no such limit.
- A session can send 2 GB through the relay (`RELAY_SESSION_QUOTA_MB`). Larger files need a direct connection or a higher limit.
- The WebRTC library is about 49 MB for all processor types; the debug APK in CI is about 47 MB. Splitting the APK by processor would shrink it.
- The app includes WebRTC's license text (`assets/licenses/WEBRTC.md`) from the library's own repository, which reportedly dates from an older version. Regenerate it before a store release, and link it from the app.

## 4. Test it on two phones

1. Install the debug APK from the Android CI run on both phones. Put one on Wi-Fi and one on mobile data.
2. Under **Sharing > Online Mode**, enter the server address and turn it on.
3. Create an invitation on one phone and scan it with the other phone's camera app, or type the code. The website opens and offers to continue in the app.
4. Send a file. The screen shows whether the connection is direct or relayed.
5. Turn off mobile data halfway, then on again. The transfer should continue from where it stopped.
6. Repeat with relay turned off, and with a file larger than 1 GB.
