/**
 * Amazon Vega OS (Kepler) headless background service listening on port 8765.
 * Note: Vega OS sandboxes apps and does not allow SYSTEM_ALERT_WINDOW overlays over third-party apps;
 * when Canvas/Laser/Media commands arrive, this service foregrounds `com.cytv.receiver.vega.main`.
 */
export interface VegaWsPayload {
  type: string;
  [key: string]: unknown;
}

export class ReceiverBackgroundService {
  private readonly port = 8765;
  private listeners: Array<(msg: VegaWsPayload) => void> = [];

  onMessage(cb: (msg: VegaWsPayload) => void): () => void {
    this.listeners.push(cb);
    return () => {
      this.listeners = this.listeners.filter((x) => x !== cb);
    };
  }

  handleIncomingJson(raw: string): VegaWsPayload | null {
    try {
      const parsed = JSON.parse(raw) as VegaWsPayload;
      if (parsed.type === 'Ping') {
        return {
          type: 'Pong',
          status: {
            deviceName: 'Amazon Vega TV',
            platform: 'VEGA_OS',
            appVersion: '1.0.0',
            overlayMode: 'NONE',
            receiverPort: this.port,
            supportsSystemOverlay: false
          }
        };
      }
      for (const cb of this.listeners) cb(parsed);
      return null;
    } catch {
      return null;
    }
  }
}

export const vegaReceiverService = new ReceiverBackgroundService();
