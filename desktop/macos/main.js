'use strict';

const fs = require('node:fs');
const path = require('node:path');
const { app, BrowserWindow } = require('electron');

const sharedEntry = fs.existsSync(path.join(__dirname, 'shared', 'local-ui-server.js'))
  ? path.join(__dirname, 'shared', 'local-ui-server.js')
  : path.join(__dirname, '..', 'shared', 'local-ui-server.js');
const { startDesktopCompanion } = require(sharedEntry);

let companion = null;
let mainWindow = null;

async function createWindow() {
  if (!companion) {
    companion = await startDesktopCompanion({ platformName: 'macOS' });
  }
  mainWindow = new BrowserWindow({
    width: 1020,
    height: 760,
    minWidth: 760,
    minHeight: 560,
    title: 'OG Share for macOS',
    titleBarStyle: 'hiddenInset',
    backgroundColor: '#080c14',
    webPreferences: {
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: true
    }
  });
  await mainWindow.loadURL(companion.uiUrl);
}

app.whenReady().then(createWindow);
app.on('activate', () => {
  if (BrowserWindow.getAllWindows().length === 0) createWindow();
});
app.on('before-quit', async () => {
  if (companion) await companion.stop();
});
app.on('window-all-closed', () => {
  if (process.platform !== 'darwin') app.quit();
});
