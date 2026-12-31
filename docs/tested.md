# How it was tested

Development phone, 2026-12-25, builds 2026122505 to 2026122508:

- arrives with a system update; becomes the home screen by itself
- home, lights, music, settings in all four directions
- banner readable on all of them and above the keyboard, stays while the
  system app restarts, takes no space when empty
- app killed: back in 0.3 s; new settings show within a second
- lights: state, on/off, presets, brightness, against a fake Home Assistant;
  a tap right after a system app crash still arrives; "Lights unavailable"
  without a server
- music without a sign-in: "Music unavailable"

Later:

- speaker, 2026-12-15, on an earlier build, with a JBL Go 3: pairs, and reconnects by
  itself 2 to 3 s after it is switched on
- real lights with presets, and music from Spotify, on a phone in use with a production
  build, 2026-12-27
- favorites, 2026-12-29, build 2026122992, with music from Spotify: the heart adds and removes the
  playlist that plays, undo puts it back in its place, no heart for a single song; sorting by
  dragging, also past the edge of a list of 30, which stays where it was scrolled to; list
  full; "Couldn't save" with the server off; a change on the server shows while music plays
- 2026-12-29, build 2026122995: renaming a favorite, undo, 30 letters at most, an empty name isn't
  saved; Back at the top left of the player, upright and on its side; the keyboard no longer
  asks about contact names

Not tested yet: the speaker dropping out while music plays, the player screen's layout
with a banner, signing out of Spotify from the server's page.
