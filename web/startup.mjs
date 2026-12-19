// Keep the platform-specific templates hidden until the first real room state.
const startup = document.getElementById('startup');
const message = startup.querySelector('span');
const retry = startup.querySelector('button');
retry.onclick = () => location.reload();
const slow = setTimeout(() => {
  message.textContent = '加载时间较长，请检查网络或重新加载。';
  retry.hidden = false;
}, 10000);
try {
  await import('./app.mjs');
  startup.remove();
} catch (error) {
  console.error('SyncWave 启动失败', error);
  document.getElementById('gate').hidden = true;
  document.getElementById('app').hidden = true;
  message.textContent = 'SyncWave 界面加载失败，请重新加载。';
  retry.hidden = false;
} finally {
  clearTimeout(slow);
}
