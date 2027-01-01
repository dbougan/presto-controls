// Exercise the offline player bridge with a synthetic Web Playback SDK event.
const assert = require('node:assert/strict')
const fs = require('node:fs')
const vm = require('node:vm')
const page = fs.readFileSync('apps/Controls/assets/music/player.html', 'utf8')
let delivered
const bridge = { window: {}, app: { state: v => { delivered = v } } }
vm.runInNewContext(page.split('<script>')[1].split('</script>')[0], bridge)
bridge.state({
  paused: true, loading: false, position: 40000, duration: 180000, repeat_mode: 2, shuffle: false,
  context: { uri: 'spotify:playlist:sample' },
  track_window: { current_track: {
    name: 'Test', uri: 'spotify:track:example', artists: [{ name: 'Artist' }], album: { images: [] }
  } }
})
assert.deepEqual(JSON.parse(delivered), {
  paused: true, loading: false, position: 40000, duration: 180000, repeat: 2, shuffle: false,
  context: 'spotify:playlist:sample', uri: 'spotify:track:example', title: 'Test', artist: 'Artist', covers: []
})
bridge.state(null)
assert.equal(delivered, '')
