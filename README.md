# Kowalski

A party game for Android: everybody dubs the same clip together, each on their own phone. One phone hosts, up to 8 play, and it all
runs over the local network. No server, no account, no ads, no tracking.

<p align="center">
  <img src="docs/stage.jpg" width="19%" alt="The stage: host a show, join one, or play alone">
  <img src="docs/editor.jpg" width="19%" alt="The clip maker with a line open for editing">
  <img src="docs/lobby.jpg" width="19%" alt="The lobby: the clip, who plays whom, and the players">
  <img src="docs/booth.jpg" width="19%" alt="The recording booth: words to read, effects and noises">
  <img src="docs/results.jpg" width="19%" alt="Points and awards">
</p>

Android 8.0 or later. Most phones take the `arm64-v8a` APK.

## A round

1. **Clip.** Search YouTube, paste or share a link, or take a video of the phone. Choose up to five minutes of it; the video itself can be up to 4 hours long. Guests can suggest clips, and the host plays one with a touch.
2. **Lobby.** The others find the show by themselves, scan the square code, or type seven letters. Each phone fetches the clip itself with yt-dlp. If YouTube is slow or refuses one, it takes the clip from the host.
3. **Booth.** One line after the other: the original plays, then you record when you are ready, hear yourself, and go on. The words light up to read along, and your voice is drawn over the original's, to see whether it sits right. Pitch, loudness, effects and noises are there if you want them, also noises that you record yourself, and a touch plays your line with them. A line that you recorded again can go back to the take before. Background noise is taken out of recordings, as much as you like, and all voices are brought to the same loudness. If the old voice still shines through, turn the clip down behind a line. Every recording is kept on the phone until the dub is done, so you can leave and go on later. A row at the top shows live who records, how far everybody is, and who is done.
4. **Premiere.** With the last voice the host's phone mixes the dub. It starts by itself on all phones at the same moment, and cheers fly over it.
5. **Votes and points.** Then the next clip, or the same one with new roles. If somebody gave a failed take away, the host shows the outtakes. The dub stays on every phone, to share or save, with its words on the video if you like. The dubs of one evening are kept together and can be watched in a row.
6. **Curtain call.** After two rounds or more the host can end the evening: a podium for everybody, who took which honor most often, and all the clips you played. Then play on, or begin a new evening with the points at nothing.

A phone that loses the connection comes back to where the show is. When the time is up, recordings are handed in by themselves, and the host can always go on without somebody.

| Rule | Choices |
| --- | --- |
| Recording | All at once, or in turns: one after the other, hearing those who came before |
| Casting | By role, relay (the clip is passed on), chaos (every line by chance) |
| Script | Read along, rewrite the lines first, improvise |
| Effects | 16 to choose from and a pitch slider, a surprise at the premiere, or none |
| Time | None, or 1 to 5 minutes |

## Dub requests

Nobody has to be there at the same time. Make a clip, tap "Ask others for their voices", and send the request:

- **As a file**, in any messaging app. Whoever gets it opens it in Kowalski, records voices, and sends it on or back. The recordings so far go with it.
- **Over Wi-Fi.** While you offer it, the request shows up on the stage of everybody there, and their recordings come in by themselves.

A request belongs to nobody: anybody who has it can add voices, pass it on, and finish it, and several people can record on one phone. The dub is put together wherever the last voice comes in. You can also finish it earlier; voices that are missing then keep their original sound.

## The clip maker

The script comes from YouTube's captions, or the phone writes it. Lines can be split, joined, moved, reworded and given to up to 8 voices, or left
to the original voice. **Two or more voices can speak at once**: tap "Add a voice" on a line, or add a line where somebody speaks already. One player can record both, one after the other. A clip can be shared as a preset: a small file with the script and the place in the video, and not the video itself.

**Screams, laughs and other sounds** can be lines too, with no words to read. The auto kit finds many of them, also in older clips ("Find screams, laughs and the like" in the menu of a clip), and "Sound" adds one by hand.

Up to 2 seconds of the video before and after come along with each new clip, as room for extra sounds, and the microphone listens a little before and after every line.

What becomes of the original voices is up to each clip: they are **cut out** while music and noises stay (where nobody speaks, the original sound is left alone), **muted** under each line, or **kept low**. Behind each line, and for any other stretch, the clip can be turned down or blocked out by hand. "Behind a dub" plays the clip as it will be heard.

The **auto kit** (220 MB, fetched once when you want it) does the automatic part on the phone itself. It lives in
[Tritomite](https://github.com/L0GIC0L/Tritomite), an app that keeps such models once for all apps with its signature:
it removes voices, writes English captions, tells speakers apart, and notices sounds without words. Without it, scripts come from YouTube only and lines are muted.

## Ideas for stuck players

With the language model of [Tritomite](https://github.com/L0GIC0L/Tritomite) on the phone (2.6 GB or more), Kowalski has ideas:

- **A scene.** In the lobby the host lets it think of what else could be going on in the clip, and picks one for everybody.
- **A line.** When you rewrite, "Ideas for this line" writes three that fit the scene, the lines before, and the time there is. Touch one to use it, and change it as you like. When you improvise, "What could I say?" does the same in the booth, and what you pick stands under the picture to be read.

Each player needs it on their own phone for ideas about their lines; the scene reaches everybody. Nothing leaves the phone for it, and
without it these buttons are not there and the game is the same.

## Good to know

- All phones have to be on the same Wi-Fi or on one phone's hotspot. A VPN can keep phones apart too, so turn it off if they do not find each other. Some guest networks keep phones apart; a hotspot helps there.
- Wear headphones to hear the clip while you record. Without them it plays silently, so that the microphone picks up your voice alone.
- Bluetooth headphones are late. "Move every recording" in the settings makes up for it.
- Downloads, the making of clips and open shows go on in the background and with the screen off. A notice shows how far they are.
- Finished dubs are exported to Movies/Kowalski, or to a folder of your choice. That folder also gets a backup of your clips after every change: links, lines and timing. The videos are fetched from YouTube again when they are needed; only those from your phone are in the backup themselves.
- What is said between the phones is not encrypted. Play on networks you trust.
- Download and share only what you may.

## What comes next

See [ROADMAP.md](ROADMAP.md).

## Building

```
./gradlew assembleRelease -PdebugSigned
./gradlew testDebugUnitTest lintDebug
./gradlew connectedDebugAndroidTest   # needs a phone or an emulator
```

## Releasing

Raise `versionName` and `versionCode` in `app/build.gradle.kts`, say what is new in `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`,
and merge to main. GitHub Actions then tests, builds, signs and publishes the version. It needs the signing key as the secret `RELEASE_KEY`.

## License

GPL 3, as the app contains [youtubedl-android](https://github.com/yausername/youtubedl-android).
The models of the auto kit are not part of the app and have licenses of their own. The folder `tritomite` is a copy of `client` from Tritomite.
