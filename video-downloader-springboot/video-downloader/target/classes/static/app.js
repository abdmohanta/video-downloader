const form = document.getElementById('downloadForm');
const input = document.getElementById('videoUrl');
const button = document.getElementById('downloadBtn');
const statusBox = document.getElementById('status');
const preparingPanel = document.getElementById('preparingPanel');
const preparingBar = document.getElementById('preparingBar');
const preparingPercent = document.getElementById('preparingPercent');
const preparingMessage = document.getElementById('preparingMessage');
const downloadPanel = document.getElementById('downloadPanel');
const downloadBar = document.getElementById('downloadBar');
const downloadPercent = document.getElementById('downloadPercent');
const downloadedSize = document.getElementById('downloadedSize');
const downloadSpeed = document.getElementById('downloadSpeed');

function formatBytes(bytes) {
  if (!Number.isFinite(bytes) || bytes <= 0) return '0 B';
  const units = ['B', 'KB', 'MB', 'GB', 'TB'];
  const index = Math.min(Math.floor(Math.log(bytes) / Math.log(1024)), units.length - 1);
  return `${(bytes / 1024 ** index).toFixed(index === 0 ? 0 : 1)} ${units[index]}`;
}

form.addEventListener('submit', async (event) => {
  event.preventDefault();
  const url = input.value.trim();
  const jobId = crypto.randomUUID ? crypto.randomUUID() : String(Date.now());
  let pollTimer;

  statusBox.className = 'status';
  statusBox.textContent = '';
  preparingPanel.hidden = false;
  downloadPanel.hidden = true;
  preparingPercent.textContent = '0%';
  preparingMessage.textContent = 'Connecting to the source…';
  preparingBar.style.width = '38%';
  button.disabled = true;

  pollTimer = setInterval(async () => {
    try {
      const poll = await fetch(`/api/progress/${jobId}`, {cache: 'no-store'});
      if (!poll.ok) return;
      const progress = await poll.json();
      preparingMessage.textContent = progress.message || 'Preparing source…';
      preparingPercent.textContent = progress.percent ? `${progress.percent}%` : 'Preparing';
    } catch (_) {}
  }, 350);

  try {
    const response = await fetch('/api/download', {
      method: 'POST',
      headers: {'Content-Type': 'application/json'},
      body: JSON.stringify({url, jobId})
    });

    if (!response.ok) {
      throw new Error(await response.text() || 'Download failed.');
    }

    clearInterval(pollTimer);
    preparingPanel.hidden = true;
    downloadPanel.hidden = false;

    const disposition = response.headers.get('Content-Disposition') || '';
    const match = disposition.match(/filename="?([^"]+)"?/i);
    const filename = match ? match[1] : 'video.mp4';
    const contentLength = Number(response.headers.get('Content-Length')) || 0;
    const reader = response.body.getReader();
    const chunks = [];
    let received = 0;
    let lastReceived = 0;
    let lastTime = performance.now();

    while (true) {
      const {done, value} = await reader.read();
      if (done) break;
      chunks.push(value);
      received += value.byteLength;

      const now = performance.now();
      const elapsed = (now - lastTime) / 1000;
      const speed = elapsed > 0 ? (received - lastReceived) / elapsed : 0;
      const percent = contentLength > 0 ? Math.min(100, Math.round(received * 100 / contentLength)) : 0;

      downloadBar.style.width = `${percent}%`;
      downloadPercent.textContent = contentLength > 0 ? `${percent}%` : 'Streaming';
      downloadedSize.textContent = contentLength > 0
        ? `${formatBytes(received)} / ${formatBytes(contentLength)}`
        : formatBytes(received);
      downloadSpeed.textContent = `${formatBytes(speed)} /s`;

      lastReceived = received;
      lastTime = now;
    }

    const blob = new Blob(chunks);
    const objectUrl = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = objectUrl;
    a.download = filename;
    document.body.appendChild(a);
    a.click();
    a.remove();
    URL.revokeObjectURL(objectUrl);

    downloadBar.style.width = '100%';
    downloadPercent.textContent = '100%';
    downloadSpeed.textContent = 'Complete';
    statusBox.className = 'status success';
    statusBox.textContent = 'Download started. Check your browser downloads.';
  } catch (error) {
    clearInterval(pollTimer);
    preparingPanel.hidden = true;
    downloadPanel.hidden = true;
    statusBox.className = 'status error';
    statusBox.textContent = error.message;
  } finally {
    button.disabled = false;
  }
});
