# Playback Card for Spotify

A source-only preview for Kav on Android. It adds a small card under the navigation steps. This is an independent extension, not a Spotify product. This folder is outside `extensions/`, so it is not included in the repository's extension bundle.

## Default: no sign-in

In Spotify for Android, open Settings and privacy and enable **Device Broadcast Status**, if the option is available. The card can show the current song and artist using the phone's local playback broadcast. This mode does not use the Spotify Web API or show cover art. If the card is blank, switch tracks after starting navigation. The existing Android media-session display is separate and requires notification access already granted in Android; the extension does not request that access.

## Optional: build with your own Spotify app

The official, read-only account connection is disabled by default. No client ID, secret, or user token is included.

For local development, register `http://127.0.0.1:8000/spotify/callback` in your own Spotify Developer Dashboard app. Set that app's client ID in `src/il/kavext/media/SpotifyConnection.java` in your local copy. Do not add a client secret or commit your settings or tokens. The extension uses PKCE with an ephemeral IPv4 loopback port and the `user-read-currently-playing` scope. While the navigation card is visible, the connected version can show cover art and link to Spotify. It does not stream music or control playback.

Spotify's Personal tier requires Premium for the developer-app owner and allows that owner plus five explicitly allowlisted Spotify users. Business access requires Spotify approval before a developer app can serve all Spotify users. Before sharing a configured build, review Spotify's [Developer Terms](https://developer.spotify.com/terms), [Developer Policy](https://developer.spotify.com/policy), and [design guidelines](https://developer.spotify.com/documentation/design), including the privacy notice, end-user agreement, and attribution requirements. The Spotify logo used for content attribution is a Spotify mark, not licensed under this repository's GPL. The extension code follows the repository's GPL-3.0 license.

Spotify documentation: [Android media notifications](https://developer.spotify.com/personal/documentation/android/tutorials/android-media-notifications), [access tiers](https://developer.spotify.com/personal/documentation/web-api/concepts/access-tiers), [redirect URLs](https://developer.spotify.com/personal/documentation/web-api/concepts/redirect_uri), and [Currently Playing](https://developer.spotify.com/personal/documentation/web-api/reference/get-the-users-currently-playing-track).

## Local checks

From this folder, run the following JDK-only tests. They do not contact Spotify:

```sh
out=$(mktemp -d)
javac -encoding UTF-8 -d "$out" \
  src/il/kavext/media/SpotifyOAuth.java src/il/kavext/media/SpotifyCallbackSession.java \
  src/il/kavext/media/SpotifyJson.java src/il/kavext/media/SpotifyNowPlaying.java \
  tests/SpotifyOAuthTest.java tests/SpotifyNowPlayingTest.java
java -cp "$out" il.kavext.media.SpotifyOAuthTest
java -cp "$out" il.kavext.media.SpotifyNowPlayingTest
```

To check the full extension, run `kavx check source-previews/playback-card` from the repository root with the [Kav extension kit](https://github.com/ImNoammm/kav-extension-kit) installed.
