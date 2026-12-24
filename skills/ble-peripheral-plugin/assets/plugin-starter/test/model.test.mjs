import assert from 'node:assert/strict'
import test from 'node:test'

import {
  INITIAL_PLUGIN_STATE,
  applyPluginCommand,
} from '../.test-build/src/model.js'

test('applies a valid command', () => {
  assert.deepEqual(
    applyPluginCommand(INITIAL_PLUGIN_STATE, { enabled: true }),
    { enabled: true, updates: 1 },
  )
})

test('rejects malformed command data', () => {
  assert.equal(applyPluginCommand(INITIAL_PLUGIN_STATE, null), null)
  assert.equal(applyPluginCommand(INITIAL_PLUGIN_STATE, { enabled: 'yes' }), null)
})
