const form = document.getElementById('downloadForm');
const input = document.getElementById('videoUrl');
const button = document.getElementById('downloadBtn');
const statusBox = document.getElementById('status');

form.addEventListener('submit', async (event) => {
  event.preventDefault();
  const url = input.value.trim();
  statusBox.className = 'status';
  statusBox.textContent = 'Checking URL and preparing your download (the first social-media download may prepare its resolver)...';
  button.disabled = true;

  try {
    const response = await fetch('/api/download', {
      method: 'POST',
      headers: {'Content-Type': 'application/json'},
      body: JSON.stringify({url})
    });
    if (!response.ok) {
      const message = await response.text();
      throw new Error(message || 'Download failed.');
    }
    const blob = await response.blob();
    const disposition = response.headers.get('Content-Disposition') || '';
    const match = disposition.match(/filename="?([^"]+)"?/i);
    const filename = match ? match[1] : 'video.mp4';
    const objectUrl = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = objectUrl; a.download = filename;
    document.body.appendChild(a); a.click(); a.remove();
    URL.revokeObjectURL(objectUrl);
    statusBox.className = 'status success';
    statusBox.textContent = 'Download started. Check your browser downloads.';
  } catch (error) {
    statusBox.className = 'status error';
    statusBox.textContent = error.message;
  } finally {
    button.disabled = false;
  }
});
