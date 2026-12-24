const { execFileSync } = require('node:child_process');
const path = require('node:path');

/** Signs the app without a certificate and checks the result. Users still have to confirm the first start. */
exports.default = async ({ appOutDir, packager }) => {
  if (process.platform !== 'darwin') return;
  const app = path.join(appOutDir, `${packager.appInfo.productFilename}.app`);
  execFileSync('codesign', ['--force', '--deep', '--sign', '-', app], { stdio: 'inherit' });
  execFileSync('codesign', ['--verify', '--deep', '--strict', app], { stdio: 'inherit' });
};
