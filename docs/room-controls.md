# Room controls

Update the controls server first. In the admin interface, open the phone’s
**Settings → Lights** and select a room. Choose an optional Home Assistant
script for **Adaptive**. Anyone using this phone can run that script, so
choose one that takes no arguments and restores just this room’s automation.
The button stays hidden until a script is selected.

## Home and Lights

A first tap or drag works even when the screen has dimmed. Moving brightness
or choosing a preset while the lights are off turns them on. Home shows the
first three room presets. The defaults are Bright (100%, 4000 K), Relax
(40%, 2700 K), Nightlight (5%, 2000 K) and, on the Lights screen, Party
(four colors spread over the bulbs, 70%).

A tapped preset is highlighted at once and stays so until the room changes, also
when the bulbs can't reach it exactly or it has several colors. Without a tap on
this phone, the highlight reflects a room reading within two percentage points of the
preset and within 100 K for white light. Small RGB differences are tolerated.
A room average cannot confirm a multicolor pattern. Adaptive triggers a
script, so it never stays highlighted.

**Last used** restores the previous settled light level and color while the
room is on, or the most recent on-state while it is off. History is local to
this phone and keyed by room. A new room has no history yet.

Wall switch changes reach the phone through Home Assistant and the control
channel. The app refreshes every 20 seconds as a backstop and every two
seconds when the server reports that its live subscription is down. While the
lights are unavailable it slows down to every 20 seconds. Connection
loss can take time to detect. For four seconds after a local adjustment, room
readings that don't fit it are ignored: bulbs report late and one by one. Then
the room reading takes over. If a command fails, that happens at once.

The eight colors look softer on the screen than what the lights get, which is
the full color. The phone’s own text size setting applies to every screen.

## Music

A filled heart is a saved playlist. Tap a playlist heart in search to save it without interrupting playback.
Use **Music → Favorites → Edit** to reorder playlists. The first three are
shortcuts on Home when stopped. Pausing keeps the player visible.

Playlists request the first track in order with shuffle and repeat off.
Selecting a song starts that song followed by an artist mix when available.
The player shows Spotify’s reported shuffle and repeat settings. Tap the
audio output above the volume slider to open speaker settings.

A song counts as playing only once it has loaded. If no sound leaves the phone for
eight seconds while Spotify's player says it plays, the app opens a new player and goes
on with the same song where it was last heard, with the same shuffle, repeat and sleep
timer. After two such attempts without sound it shows a problem instead.

**Sleep timer** offers 15, 30 or 60 minutes, a custom 1–120 minutes, or the
end of the current song. Fixed timers count through pauses and track changes.
The end-of-song timer waits while paused and stops on a track change. Picking
a different playlist or song clears that option. Leaving the player keeps the
timer running. Stopping playback or restarting the player process clears it.

## Display and About

The gear at the top of Home opens Settings. Day brightness applies from 7 am to 9 pm local time.
**About Presto**, the circled i opposite the gear, temporarily raises brightness for scanning and links to
[the Presto source](https://github.com/dbougan/presto-os).

## Checks before rollout

Run `tests/run.sh` with a JDK 17+ and Node.js. It checks preset matching,
sleep timer calculations and the JavaScript player bridge offline. Build
`PrestoControls` in the target Android tree for device testing.

- [ ] Rotate the phone with a system banner present. Check Home, Lights,
      the player, search with the keyboard open, and About.
- [ ] After a minute idle, drag brightness while off. Check the first gesture,
      a wall switch change, preset selection, Last used and Adaptive.
- [ ] Interrupt the Home Assistant subscription while keeping REST available.
      Check fallback, reconnection and that another room stays independent.
- [ ] Heart a search result during playback, reorder favorites, stop playback
      and start the new first shortcut. Check shuffle, repeat and track progress.
- [ ] Disconnect and reconnect the speaker. Check the output label and volume.
      Try a one-minute timer from Home after leaving the player, then try end
      of song with a pause and resume.
- [ ] Scan the About code and confirm dismissal restores the display level.
