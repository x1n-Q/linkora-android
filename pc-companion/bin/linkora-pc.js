#!/usr/bin/env node
// Linkora Panel: local PC dashboard for a paired Linkora Android phone host.
//
// The Android phone runs all projects, runtimes, and databases. This PC process
// stores no secrets on disk and binds to 127.0.0.1 only.

import os from 'node:os';
import process from 'node:process';
import { createController } from '../lib/controller.js';
import { createUiServer, DEFAULT_UI_PORT, UI_HOST } from '../lib/ui.js';

function usage() {
  return [
    'Usage: linkora-pc [--port 47825] [--name "my-laptop"]',
    '',
    'Starts the local companion on http://127.0.0.1:47825 (loopback only).',
    'Pair from that page using the code shown in Linkora > Settings > PC Control.',
    '',
    '  --port   local management port (default 47825)',
    '  --name   how this PC appears on the phone (default: hostname)',
    '  --help   show this text',
  ].join('\n');
}

function parseArgs(argv) {
  const options = { port: DEFAULT_UI_PORT, name: null };
  for (let index = 0; index < argv.length; index += 1) {
    const arg = argv[index];
    if (arg === '--help' || arg === '-h') return { help: true };
    if (arg === '--port') {
      options.port = Number(argv[index + 1]);
      index += 1;
      continue;
    }
    if (arg === '--name') {
      options.name = argv[index + 1];
      index += 1;
      continue;
    }
    throw new Error(`Unknown option: ${arg}`);
  }
  if (!Number.isInteger(options.port) || options.port <= 0 || options.port > 65535) {
    throw new Error('--port must be an integer between 1 and 65535.');
  }
  return options;
}

async function main() {
  let options;
  try {
    options = parseArgs(process.argv.slice(2));
  } catch (error) {
    console.error(error.message);
    console.error(usage());
    process.exit(2);
  }
  if (options.help) {
    console.log(usage());
    return;
  }

  const defaultName = (os.hostname() || 'pc-panel').replace(/[\r\n\t]/g, '').slice(0, 64) || 'pc-panel';
  const name = options.name || process.env.LINKORA_PC_NAME || defaultName;
  const controller = createController({ name });
  const ui = createUiServer(controller, { port: options.port });
  try {
    await ui.listen();
  } catch (error) {
    console.error(`Could not listen on ${UI_HOST}:${options.port}: ${error.message}`);
    process.exit(1);
  }
  console.log(`Linkora Panel on http://${UI_HOST}:${options.port} (loopback only)`);
  console.log('Pair from that page using the code shown in Linkora > Settings > PC Control on the phone.');

  const shutdown = () => {
    ui.close().finally(() => process.exit(0));
  };
  process.on('SIGINT', shutdown);
  process.on('SIGTERM', shutdown);
}

main();
