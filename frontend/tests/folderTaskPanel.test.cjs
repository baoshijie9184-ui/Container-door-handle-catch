const test = require('node:test');
const assert = require('node:assert/strict');

test('isFolderDetectionSession enables task panel only for image folder detection sessions', async () => {
  const { isFolderDetectionSession } = await import('../src/utils/folderTaskPanel.js');

  assert.equal(isFolderDetectionSession({ messages: [{ role: 'user', content: '查一下当前待审批报告数量' }] }), false);
  assert.equal(isFolderDetectionSession({ messages: [{ role: 'user', content: '/agent-reach 帮我看下新闻' }], files: [{ folder: 'uploads', name: 'notes.pdf', contentType: 'application/pdf' }] }), false);
  assert.equal(isFolderDetectionSession({ files: [{ folder: 'uploads', name: 'handle_01.jpg', contentType: 'image/jpeg' }] }), true);
  assert.equal(isFolderDetectionSession({ messages: [{ role: 'user', content: '帮我做一下图片文件夹检测' }] }), true);
  assert.equal(isFolderDetectionSession({ items: [{ kind: 'EXECUTION', data: { toolName: 'propose_detection_task' } }] }), true);
  assert.equal(isFolderDetectionSession({ messages: [{ data: { capture: { imageFolderName: 'batch-20261205' } } }] }), true);
});

test('hasWorkbenchAttention surfaces task panel only for recovery, plan, or tool review, not normal questions', async () => {
  const { hasWorkbenchAttention } = await import('../src/utils/folderTaskPanel.js');

  assert.equal(hasWorkbenchAttention({ items: [{ kind: 'CHILD', status: 'COMPLETED' }], attentionPhase: 'IDLE' }), false);
  assert.equal(hasWorkbenchAttention({ items: [{ kind: 'CHILD', status: 'RUNNING' }], attentionPhase: 'WAITING_CHILD' }), false);
  assert.equal(hasWorkbenchAttention({ items: [{ kind: 'QUESTION', status: 'PENDING', data: { questionType: 'TEXT' } }], attentionPhase: 'WAITING_INPUT' }), false);
  assert.equal(hasWorkbenchAttention({ attentionPhase: 'AWAITING_RECOVERY' }), true);
  assert.equal(hasWorkbenchAttention({ items: [{ kind: 'CHILD', status: 'NEEDS_REVIEW' }], attentionPhase: 'WAITING_CHILD' }), true);
  assert.equal(hasWorkbenchAttention({ items: [{ kind: 'PLAN', status: 'PENDING' }] }), true);
  assert.equal(hasWorkbenchAttention({ pendingToolReview: 'review-1' }), true);
});
