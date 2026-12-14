const { spawn } = require('child_process');
const fs = require('fs');
const path = require('path');

const root = path.resolve(__dirname, '..');
const frontendDir = path.join(root, 'frontend');
const envPath = path.join(root, '.env');

if (fs.existsSync(envPath)) {
  process.loadEnvFile(envPath);
}

function startProcess(command, args, cwd, label) {
  const child = spawn(command, args, {
    cwd,
    shell: true,
    stdio: 'inherit',
    env: { ...process.env, FORCE_COLOR: 'true' }
  });

  child.on('exit', (code) => {
    if (code !== 0) {
      console.error(`\n${label} finalizó con código ${code}`);
    }
  });

  return child;
}

function runCommand(command, args, cwd) {
  return new Promise((resolve, reject) => {
    const child = spawn(command, args, {
      cwd,
      shell: true,
      stdio: 'inherit',
      env: { ...process.env, FORCE_COLOR: 'true' }
    });

    child.once('error', reject);
    child.once('exit', (code) => resolve(code ?? 1));
  });
}

async function startDevelopmentEnvironment() {
  console.log('Iniciando microservicios de BusinessFlow con Docker Compose...');
  const composeFiles = ['-f', 'docker-compose.yml'];
  if (fs.existsSync(path.join(root, 'docker-compose.local.yml'))) {
    composeFiles.push('-f', 'docker-compose.local.yml');
  }
  const composeExitCode = await runCommand(
    'docker',
    ['compose', ...composeFiles, 'up', '-d', '--build'],
    root
  );
  if (composeExitCode !== 0) {
    throw new Error(`Docker Compose finalizó con código ${composeExitCode}. Revisa .env y Docker Desktop.`);
  }

  console.log('Gateway: http://localhost:8080');
  console.log('BFF: http://localhost:8090');
  console.log('Frontend: http://localhost:3000');
  startProcess('npm', ['run', 'dev', '--', '--host', '0.0.0.0'], frontendDir, 'Frontend');
}

startDevelopmentEnvironment().catch((error) => {
  console.error(error.message);
  process.exitCode = 1;
});
