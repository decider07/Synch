import assert from 'node:assert/strict';
import test from 'node:test';
import {
  computeCssTransformAndFit,
  createInitialWebReceiverState,
  reduceWebReceiverMessage
} from '../dist/receiverEngine.js';

test('web receiver state machine handles canvas, queue, and transforms', () => {
  let st = createInitialWebReceiverState();
  st = reduceWebReceiverMessage(st, {
    type: 'DrawStrokeStart',
    strokeId: 's1',
    x: 0.2,
    y: 0.3,
    colorHex: '#38BDF8',
    widthPx: 10
  });
  st = reduceWebReceiverMessage(st, { type: 'DrawStrokeMove', strokeId: 's1', x: 0.8, y: 0.9 });
  assert.equal(st.overlayMode, 'CANVAS');
  assert.equal(st.strokes[0].points.length, 2);

  st = reduceWebReceiverMessage(st, { type: 'CanvasUndo' });
  assert.equal(st.strokes.length, 0);

  st = reduceWebReceiverMessage(st, {
    type: 'MediaPlayQueue',
    items: [
      { url: 'http://192.168.43.1:8080/media/1', title: 'Intro', mimeType: 'video/mp4', kind: 'VIDEO' },
      { url: 'http://192.168.43.1:8080/media/2', title: 'Audio', mimeType: 'audio/flac', kind: 'AUDIO' }
    ],
    startIndex: 0,
    loopQueue: true
  });
  assert.equal(st.overlayMode, 'MEDIA');
  assert.equal(st.currentIndex, 0);

  st = reduceWebReceiverMessage(st, { type: 'MediaControl', action: 'NEXT' });
  assert.equal(st.currentIndex, 1);
  st = reduceWebReceiverMessage(st, { type: 'MediaControl', action: 'NEXT' });
  assert.equal(st.currentIndex, 0);

  st = reduceWebReceiverMessage(st, { type: 'MediaSetTransform', rotationDegrees: 90, aspectMode: 'RATIO_9_16' });
  const css = computeCssTransformAndFit(st.rotationDegrees, st.aspectMode, 1920, 1080);
  assert.equal(css.transformCss, 'rotate(90deg)');
  assert.equal(css.objectFit, 'contain');

  st = reduceWebReceiverMessage(st, { type: 'MirrorStart', streamUrl: 'http://192.168.43.1:8080/mirror/stream.mjpeg' });
  assert.equal(st.overlayMode, 'MIRROR');
  assert.equal(st.mirrorStreamUrl, 'http://192.168.43.1:8080/mirror/stream.mjpeg');
  st = reduceWebReceiverMessage(st, { type: 'MirrorStop' });
  assert.equal(st.overlayMode, 'NONE');
  assert.equal(st.mirrorStreamUrl, null);
});
