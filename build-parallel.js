const { spawn } = require('child_process');

const buildType = process.argv[2] === 'release' ? 'release' : 'debug';
const isWindows = process.platform === 'win32';
const gradleCmd = isWindows ? 'gradlew.bat' : './gradlew';
const androidTask = buildType === 'release' ? ':app:assembleRelease' : ':app:assembleDebug';

/** Starts one build step and rejects on a nonzero exit or launch failure. */
function runProcess(cmd, args, name) {
    return new Promise((resolve, reject) => {
        const proc = spawn(cmd, args, { stdio: 'inherit', shell: true });
        proc.on('close', (code) => {
            if (code === 0) {
                console.log(`[OK] ${name} completed successfully.`);
                resolve();
            } else {
                reject(new Error(`${name} failed with exit code ${code}`));
            }
        });
        proc.on('error', (err) => reject(err));
    });
}

/** Builds both Gradle deliverables in one task graph, then packages the verified Windows image. */
async function build() {
    console.log(`[INFO] Building IVIDS (${buildType} mode)...`);
    const gradleTasks = isWindows ? [androidTask, ':composeApp:verifyDesktopDistribution'] : [androidTask];
    await runProcess(gradleCmd, gradleTasks, 'Gradle Build');
    await runProcess(isWindows ? 'npx.cmd' : 'npx', ['electron-builder'], 'Windows (Electron) Build');
    console.log('[OK] Android and Windows builds completed successfully.');
}

build().catch((err) => {
    console.error('[ERROR]', err.message);
    process.exitCode = 1;
});
