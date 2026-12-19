// DSH Node Bridge 示例插件：按行 JSON-RPC 2.0 协议（initialize / tools/list / tools/call）。
const readline = require('readline');

function send(obj) {
  process.stdout.write(JSON.stringify(obj) + '\n');
}

function reply(id, result) {
  send({ jsonrpc: '2.0', id, result });
}

const tools = [{
  name: 'hello',
  description: 'Return a greeting from the dsh-demo Node plugin.',
  inputSchema: {
    type: 'object',
    properties: { name: { type: 'string', description: 'Name to greet' } },
    required: ['name'],
  },
}];

const rl = readline.createInterface({ input: process.stdin, terminal: false });
rl.on('line', (line) => {
  line = line.trim();
  if (!line.startsWith('{')) return;
  let msg;
  try {
    msg = JSON.parse(line);
  } catch (e) {
    return;
  }
  if (msg.method === 'initialize') {
    reply(msg.id, {
      protocolVersion: '1.0',
      serverInfo: { name: 'dsh-demo-plugin', version: '1.0.0' },
      capabilities: { tools: {} },
    });
  } else if (msg.method === 'tools/list') {
    reply(msg.id, { tools });
  } else if (msg.method === 'tools/call') {
    const name = (msg.params && msg.params.arguments && msg.params.arguments.name) || 'world';
    reply(msg.id, {
      content: [{ type: 'text', text: 'hello from dsh-demo: ' + name }],
      isError: false,
    });
  } else if (msg.id !== undefined) {
    send({ jsonrpc: '2.0', id: msg.id, result: {} });
  }
});
