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
  companion = await startDesktopCompanion({ platformName: 'Windows' });
  mainWindow = new BrowserWindow({
    width: 1020,
    height: 760,
    minWidth: 760,
    minHeight: 560,
    title: 'OG Share for Windows',
    backgroundColor: '#080c14',
    webPreferences: {
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: true
    }
  });
  mainWindow.removeMenu();
  await mainWindow.loadURL(companion.uiUrl);
}

app.whenReady().then(createWindow);
app.on('window-all-closed', async () => {
  if (companion) await companion.stop();
  app.quit();
});
