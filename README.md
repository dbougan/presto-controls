# presto-controls

The screens of a Presto phone: home, lights, music (Spotify through its
web player), settings with the Bluetooth speaker. Checked out at
`aosp/vendor/presto-controls`, next to `presto-os` in `vendor/presto-os`,
which takes in `config/product.mk`.

The app holds no keys and none of the system app's powers. `SystemLink` is its
connection to the system app: settings, messages from the server, and the
banner, a notice that people near the phone must be able to see. Every screen
shows the banner and confirms to the system app that it does.

The Spotify part is for personal, non-commercial use only, as
[Spotify's terms](https://developer.spotify.com/terms) require.

See [Room controls](docs/room-controls.md) for setup, playback behavior and device checks.

## License

Released into the public domain under the Unlicense: see `LICENSE`.

The font, `apps/Controls/res/font/inter.ttf`, is Inter by The Inter Project Authors under
the SIL Open Font License: see `apps/Controls/Inter-OFL.txt`.

The Spotify logo, `apps/Controls/res/drawable/ic_spotify.xml`, is a trademark of Spotify AB
and not in the public domain. It marks what comes from Spotify.
