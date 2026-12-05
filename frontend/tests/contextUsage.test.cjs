const test = require('node:test');
const assert = require('node:assert/strict');

test('computeContextUsage reports provider tokens, estimates from messages, and sets warning tones', async () => {
  const { computeContextUsage } = await import('../src/utils/contextUsage.js');

  const empty = computeContextUsage({});
  assert.equal(empty.usedTokens, 0);
  assert.equal(empty.percent, 0);
  assert.equal(empty.tone, 'normal');

  const fromMsgs = computeContextUsage({ messages: [{ content: 'a'.repeat(4000) }] });
  assert.equal(fromMsgs.usedTokens, 3000);
  assert.equal(fromMsgs.source, 'estimated');
  assert.equal(fromMsgs.shortLabel, '3.0k / 128k');

  const reported = computeContextUsage({
    workbenchItems: [{ kind: 'USAGE', data: { purpose: 'AGENT_REASONING', inputTokens: 96000, outputTokens: 2000 } }],
    contextWindow: 128000
  });
  assert.equal(reported.usedTokens, 98000);
  assert.equal(reported.source, 'reported');
  assert.equal(reported.tone, 'warning');
  assert.equal(reported.percent, 77);
});
