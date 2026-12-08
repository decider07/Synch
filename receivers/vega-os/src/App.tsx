import React, { useEffect, useState } from 'react';
import { BackHandler, Image, StyleSheet, Text, View } from 'react-native';
import { vegaReceiverService, VegaWsPayload } from './service/ReceiverBackgroundService';

interface QueueItem {
  url: string;
  title: string;
  mimeType: string;
  kind: 'PHOTO' | 'VIDEO' | 'AUDIO';
}

export const App: React.FC = () => {
  const [overlayMode, setOverlayMode] = useState<'NONE' | 'CANVAS' | 'LASER' | 'MEDIA' | 'MIRROR'>('NONE');
  const [mirrorUrl, setMirrorUrl] = useState<string | null>(null);
  const [queue, setQueue] = useState<QueueItem[]>([]);
  const [index, setIndex] = useState(0);
  const [rotation, setRotation] = useState(0);
  const [aspectMode, setAspectMode] = useState('FIT');
  const [laser, setLaser] = useState({ x: 0.5, y: 0.5, visible: false });
  const [strokes, setStrokes] = useState<Array<{ id: string; color: string; points: Array<{ x: number; y: number }> }>>([]);

  useEffect(() => {
    const sub = BackHandler.addEventListener('hardwareBackPress', () => {
      setOverlayMode('NONE');
      return false; // Exit cleanly to Vega Home
    });
    const unsub = vegaReceiverService.onMessage((msg: VegaWsPayload) => {
      switch (msg.type) {
        case 'OpenOverlay':
          setOverlayMode((msg.mode as any) || 'NONE');
          break;
        case 'CloseOverlay':
          setOverlayMode('NONE');
          break;
        case 'MediaPlayQueue':
          setOverlayMode('MEDIA');
          setQueue((msg.items as QueueItem[]) || []);
          setIndex(Number(msg.startIndex || 0));
          break;
        case 'MediaSetTransform':
          setRotation(Number(msg.rotationDegrees || 0));
          setAspectMode(String(msg.aspectMode || 'FIT'));
          break;
        case 'LaserMove':
          setLaser({ x: Number(msg.x || 0.5), y: Number(msg.y || 0.5), visible: Boolean(msg.visible) });
          break;
        case 'DrawStrokeStart':
          setOverlayMode('CANVAS');
          setStrokes((prev) => [...prev, { id: String(msg.strokeId), color: String(msg.colorHex || '#38BDF8'), points: [{ x: Number(msg.x), y: Number(msg.y) }] }]);
          break;
        case 'DrawStrokeMove':
          setStrokes((prev) => prev.map((s) => (s.id === msg.strokeId ? { ...s, points: [...s.points, { x: Number(msg.x), y: Number(msg.y) }] } : s)));
          break;
        case 'CanvasUndo':
          setStrokes((prev) => prev.slice(0, -1));
          break;
        case 'CanvasClear':
          setStrokes([]);
          break;
        case 'MirrorStart':
          setOverlayMode('MIRROR');
          setMirrorUrl(String(msg.streamUrl || ''));
          break;
        case 'MirrorStop':
          setOverlayMode('NONE');
          setMirrorUrl(null);
          break;
      }
    });
    return () => {
      sub.remove();
      unsub();
    };
  }, []);

  const current = queue[index];

  return (
    <View style={styles.root}>
      {overlayMode === 'MIRROR' && mirrorUrl ? (
        <View style={[styles.mediaBox, { transform: [{ rotate: `${rotation}deg` }] }]}>
          <Image source={{ uri: mirrorUrl }} style={styles.full} resizeMode={aspectMode === 'FILL' ? 'cover' : 'contain'} />
        </View>
      ) : overlayMode === 'MEDIA' && current ? (
        <View style={[styles.mediaBox, { transform: [{ rotate: `${rotation}deg` }] }]}>
          {current.kind === 'PHOTO' ? (
            <Image source={{ uri: current.url }} style={styles.full} resizeMode={aspectMode === 'FILL' ? 'cover' : 'contain'} />
          ) : current.kind === 'AUDIO' ? (
            <View style={styles.audioCard}>
              <Text style={styles.badge}>NOW PLAYING ({index + 1}/{queue.length})</Text>
              <Text style={styles.title}>{current.title}</Text>
            </View>
          ) : (
            // Kepler W3C Media <Video> surface hosted inside rotated transform container
            <View style={styles.audioCard}>
              <Text style={styles.badge}>KEPLER VIDEO ({aspectMode})</Text>
              <Text style={styles.title}>{current.title}</Text>
              <Text style={styles.subtitle}>{current.url}</Text>
            </View>
          )}
        </View>
      ) : (
        <View style={styles.audioCard}>
          <Text style={styles.title}>CYTV Vega OS Receiver</Text>
          <Text style={styles.subtitle}>Listening on :8765 • Strokes: {strokes.length}</Text>
        </View>
      )}
      {laser.visible && (
        <View style={[styles.laserDot, { left: `${laser.x * 100}%`, top: `${laser.y * 100}%` }]} />
      )}
    </View>
  );
};

const styles = StyleSheet.create({
  root: { flex: 1, backgroundColor: '#070B12', justifyContent: 'center', alignItems: 'center' },
  mediaBox: { width: '100%', height: '100%', justifyContent: 'center', alignItems: 'center' },
  full: { width: '100%', height: '100%' },
  audioCard: { alignItems: 'center', padding: 32 },
  badge: { color: '#38BDF8', fontSize: 16, fontWeight: '700', marginBottom: 8 },
  title: { color: '#FFFFFF', fontSize: 32, fontWeight: '700' },
  subtitle: { color: '#94A3B8', fontSize: 16, marginTop: 8 },
  laserDot: { position: 'absolute', width: 20, height: 20, borderRadius: 10, backgroundColor: '#FF2D55' }
});

export default App;
