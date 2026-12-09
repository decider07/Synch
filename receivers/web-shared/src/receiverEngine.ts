export type AspectMode =
  | 'FIT'
  | 'FILL'
  | 'STRETCH'
  | 'RATIO_16_9'
  | 'RATIO_4_3'
  | 'RATIO_21_9'
  | 'RATIO_1_1'
  | 'RATIO_9_16';

export type MediaKind = 'PHOTO' | 'VIDEO' | 'AUDIO';

export interface MediaQueueItem {
  url: string;
  title: string;
  mimeType: string;
  kind: MediaKind;
}

export interface CanvasStroke {
  strokeId: string;
  colorHex: string;
  widthPx: number;
  isEraser: boolean;
  points: Array<{ x: number; y: number }>;
}

export interface WebReceiverState {
  overlayMode: 'NONE' | 'CANVAS' | 'LASER' | 'MEDIA' | 'MIRROR';
  strokes: CanvasStroke[];
  laser: { x: number; y: number; visible: boolean; colorHex: string };
  queue: MediaQueueItem[];
  currentIndex: number;
  loopQueue: boolean;
  isPlaying: boolean;
  rotationDegrees: number;
  aspectMode: AspectMode;
  mirrorStreamUrl: string | null;
  mirrorAudioUrl: string | null;
}

export function createInitialWebReceiverState(): WebReceiverState {
  return {
    overlayMode: 'NONE',
    strokes: [],
    laser: { x: 0.5, y: 0.5, visible: false, colorHex: '#FF2D55' },
    queue: [],
    currentIndex: 0,
    loopQueue: false,
    isPlaying: false,
    rotationDegrees: 0,
    aspectMode: 'FIT',
    mirrorStreamUrl: null,
    mirrorAudioUrl: null
  };
}

export function computeCssTransformAndFit(
  rotationDegrees: number,
  aspectMode: AspectMode,
  viewportW: number,
  viewportH: number
): { transformCss: string; objectFit: 'contain' | 'cover' | 'fill'; boxWidthPx: number; boxHeightPx: number } {
  const norm = (((rotationDegrees % 360) + 360) % 360);
  const quarter = norm === 90 || norm === 270;
  const availW = quarter ? viewportH : viewportW;
  const availH = quarter ? viewportW : viewportH;

  const ratioMap: Record<string, number> = {
    RATIO_16_9: 16 / 9,
    RATIO_4_3: 4 / 3,
    RATIO_21_9: 21 / 9,
    RATIO_1_1: 1,
    RATIO_9_16: 9 / 16
  };

  let boxW = availW;
  let boxH = availH;
  const targetRatio = ratioMap[aspectMode];
  if (targetRatio) {
    const parentRatio = availW / Math.max(1, availH);
    if (parentRatio > targetRatio) {
      boxW = availH * targetRatio;
      boxH = availH;
    } else {
      boxW = availW;
      boxH = availW / targetRatio;
    }
  }

  const objectFit: 'contain' | 'cover' | 'fill' =
    aspectMode === 'FILL' ? 'cover' : aspectMode === 'STRETCH' ? 'fill' : 'contain';

  return {
    transformCss: `rotate(${norm}deg)`,
    objectFit,
    boxWidthPx: Math.round(boxW),
    boxHeightPx: Math.round(boxH)
  };
}

export function reduceWebReceiverMessage(state: WebReceiverState, msg: Record<string, any>): WebReceiverState {
  switch (msg.type) {
    case 'OpenOverlay':
      return { ...state, overlayMode: msg.mode ?? 'NONE' };
    case 'CloseOverlay':
      return {
        ...state,
        overlayMode: 'NONE',
        isPlaying: false,
        mirrorStreamUrl: null,
        laser: { ...state.laser, visible: false }
      };
    case 'DrawStrokeStart':
      return {
        ...state,
        overlayMode: 'CANVAS',
        strokes: [
          ...state.strokes,
          {
            strokeId: String(msg.strokeId),
            colorHex: String(msg.colorHex ?? '#38BDF8'),
            widthPx: Number(msg.widthPx ?? 8),
            isEraser: Boolean(msg.isEraser),
            points: [{ x: Number(msg.x ?? 0), y: Number(msg.y ?? 0) }]
          }
        ]
      };
    case 'DrawStrokeMove':
      return {
        ...state,
        strokes: state.strokes.map((s) =>
          s.strokeId === msg.strokeId
            ? { ...s, points: [...s.points, { x: Number(msg.x), y: Number(msg.y) }] }
            : s
        )
      };
    case 'CanvasUndo':
      return { ...state, strokes: state.strokes.slice(0, -1) };
    case 'CanvasClear':
      return { ...state, strokes: [] };
    case 'LaserMove':
      return {
        ...state,
        overlayMode: state.overlayMode === 'NONE' && msg.visible ? 'LASER' : state.overlayMode,
        laser: {
          x: Math.min(1, Math.max(0, Number(msg.x ?? 0.5))),
          y: Math.min(1, Math.max(0, Number(msg.y ?? 0.5))),
          visible: Boolean(msg.visible),
          colorHex: String(msg.colorHex ?? '#FF2D55')
        }
      };
    case 'MediaPlayQueue': {
      const items = (msg.items ?? []) as MediaQueueItem[];
      const idx = items.length ? Math.min(items.length - 1, Math.max(0, Number(msg.startIndex ?? 0))) : 0;
      return {
        ...state,
        overlayMode: 'MEDIA',
        queue: items,
        currentIndex: idx,
        loopQueue: Boolean(msg.loopQueue),
        isPlaying: items.length > 0
      };
    }
    case 'MediaSetTransform':
      return {
        ...state,
        rotationDegrees: (((Number(msg.rotationDegrees ?? 0) % 360) + 360) % 360),
        aspectMode: (msg.aspectMode ?? 'FIT') as AspectMode
      };
    case 'MediaControl': {
      const action = String(msg.action);
      if (action === 'PLAY_PAUSE') return { ...state, isPlaying: !state.isPlaying };
      if (action === 'ROTATE_CW') return { ...state, rotationDegrees: (state.rotationDegrees + 90) % 360 };
      if (action === 'NEXT' && state.queue.length > 0) {
        const next = state.currentIndex + 1;
        const resolved = next < state.queue.length ? next : state.loopQueue ? 0 : state.queue.length - 1;
        return { ...state, currentIndex: resolved, isPlaying: true };
      }
      if (action === 'PREV' && state.queue.length > 0) {
        const prev = state.currentIndex - 1;
        const resolved = prev >= 0 ? prev : state.loopQueue ? state.queue.length - 1 : 0;
        return { ...state, currentIndex: resolved, isPlaying: true };
      }
      return state;
    }
    case 'MirrorStart':
      return {
        ...state,
        overlayMode: 'MIRROR',
        mirrorStreamUrl: String(msg.streamUrl ?? ''),
        mirrorAudioUrl: msg.audioStreamUrl ? String(msg.audioStreamUrl) : null,
        isPlaying: true
      };
    case 'MirrorStop':
      return {
        ...state,
        overlayMode: state.overlayMode === 'MIRROR' ? 'NONE' : state.overlayMode,
        mirrorStreamUrl: null,
        mirrorAudioUrl: null,
        isPlaying: state.overlayMode === 'MIRROR' ? false : state.isPlaying
      };
    default:
      return state;
  }
}
