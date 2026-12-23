'use strict';

const path = require('node:path');
const fs = require('node:fs');
const sharedEntry = fs.existsSync(path.join(__dirname, 'shared', 'local-ui-server.js'))
  ? path.join(__dirname, 'shared', 'local-ui-server.js')
  : path.join(__dirname, '..', 'shared', 'local-ui-server.js');
const { startDesktopCompanion } = require(sharedEntry);

startDesktopCompanion({ platformName: 'macOS' }).then((c) => {
  console.log(`OG Share macOS Companion running`);
  console.log(`UI:       ${c.uiUrl}`);
  console.log(`LAN Port: ${c.lanPort} (TLS 1.3)`);
});
