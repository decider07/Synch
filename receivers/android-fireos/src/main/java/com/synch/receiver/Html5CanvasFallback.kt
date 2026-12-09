package com.synch.receiver

object Html5CanvasFallback {
    val HTML: String = """
        <!DOCTYPE html>
        <html lang="en">
        <head>
          <meta charset="utf-8" />
          <meta name="viewport" content="width=device-width,initial-scale=1" />
          <title>CYTV Canvas &amp; Media Receiver</title>
          <style>
            html, body { margin:0; padding:0; width:100%; height:100%; background:#070B12; overflow:hidden; color:#fff; font-family:system-ui,sans-serif; }
            #stage { position:relative; width:100vw; height:100vh; display:flex; align-items:center; justify-content:center; }
            canvas { position:absolute; inset:0; width:100%; height:100%; pointer-events:none; }
            #laser { position:absolute; width:24px; height:24px; border-radius:50%; background:radial-gradient(circle, #ff2d55 35%, rgba(255,45,85,0.2) 75%); transform:translate(-50%,-50%); display:none; pointer-events:none; }
            #hud { position:fixed; top:12px; left:14px; font-size:12px; color:#94a3b8; z-index:10; }
          </style>
        </head>
        <body>
          <div id="hud">CYTV Browser Fallback • Connecting...</div>
          <div id="stage">
            <canvas id="ink"></canvas>
            <div id="laser"></div>
          </div>
          <script>
            const canvas = document.getElementById('ink');
            const ctx = canvas.getContext('2d');
            const laser = document.getElementById('laser');
            const hud = document.getElementById('hud');
            const strokes = [];
            function resize() { canvas.width = window.innerWidth; canvas.height = window.innerHeight; redraw(); }
            window.addEventListener('resize', resize); resize();
            function redraw() {
              ctx.clearRect(0, 0, canvas.width, canvas.height);
              for (const s of strokes) {
                if (!s.points.length) continue;
                ctx.beginPath();
                ctx.strokeStyle = s.isEraser ? '#070B12' : s.colorHex;
                ctx.lineWidth = s.widthPx;
                ctx.lineCap = 'round';
                ctx.lineJoin = 'round';
                ctx.moveTo(s.points[0].x * canvas.width, s.points[0].y * canvas.height);
                for (let i = 1; i < s.points.length; i++) ctx.lineTo(s.points[i].x * canvas.width, s.points[i].y * canvas.height);
                ctx.stroke();
              }
            }
            const ws = new WebSocket((location.protocol === 'https:' ? 'wss://' : 'ws://') + location.host + '/ws');
            ws.onopen = () => hud.textContent = 'CYTV Connected (' + location.host + ')';
            ws.onmessage = (ev) => {
              const msg = JSON.parse(ev.data);
              if (msg.type === 'DrawStrokeStart') { strokes.push({ id: msg.strokeId, colorHex: msg.colorHex, widthPx: msg.widthPx, isEraser: !!msg.isEraser, points: [{ x: msg.x, y: msg.y }] }); redraw(); }
              else if (msg.type === 'DrawStrokeMove') { const s = strokes.find(x => x.id === msg.strokeId); if (s) { s.points.push({ x: msg.x, y: msg.y }); redraw(); } }
              else if (msg.type === 'CanvasUndo') { strokes.pop(); redraw(); }
              else if (msg.type === 'CanvasClear') { strokes.length = 0; redraw(); }
              else if (msg.type === 'LaserMove') { laser.style.display = msg.visible ? 'block' : 'none'; laser.style.left = (msg.x * 100) + 'vw'; laser.style.top = (msg.y * 100) + 'vh'; }
            };
          </script>
        </body>
        </html>
    """.trimIndent()
}
