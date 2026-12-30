/* Parse browser and Electron source only; never import or execute the application. */
const { readdirSync, readFileSync, writeFileSync } = require('node:fs');
const { join, relative, resolve, sep } = require('node:path');
const { runInNewContext } = require('node:vm');

/** Uses the Acorn parser already embedded in the installed Node runtime. */
function existingParser() {
    const source = process.binding('natives')['internal/deps/acorn/acorn/dist/acorn'];
    if (!source) throw new Error('Node with bundled Acorn is required for architecture generation (Node 24 supported).');
    const exports = {};
    runInNewContext(source, { exports, module: { exports } });
    return exports;
}

/** Walks owned application assets only; dependencies, build output and tests are excluded. */
function sourceFiles(directory) {
    return readdirSync(directory, { withFileTypes: true }).flatMap(item => {
        const path = join(directory, item.name);
        if (item.isDirectory()) return sourceFiles(path);
        return item.isFile() && /\.(?:[cm]?js)$/.test(item.name) ? [path] : [];
    });
}

/** Extracts identifier names without string values, method bodies, or initializer text. */
function identifier(node) {
    return node && ['Identifier', 'PrivateIdentifier'].includes(node.type) ? node.name : null;
}

/** Describes declared member names, with JavaScript types deliberately left unknown. */
function describeClass(node, name) {
    const details = [`class ${name}`];
    const parent = identifier(node.superClass);
    if (parent) details.push(`extends ${parent}`);
    for (const field of node.body.body) {
        const key = identifier(field.key);
        if (!key || field.computed) continue;
        if (field.type === 'MethodDefinition') details.push(`operation ${key}`);
        if (field.type === 'PropertyDefinition') details.push(`field ${field.key.type === 'PrivateIdentifier' ? '#' : ''}${key}`);
    }
    return details;
}

/** Records declarations and resolves only imports that point to another scanned local module. */
function inventory(tree, path, owned) {
    const result = [];
    const edges = new Set();
    for (const statement of tree.body) {
        const imp = statement.source?.value;
        if (typeof imp === 'string' && imp.startsWith('.') && owned.has(resolve(path, '..', imp))) {
            edges.add(resolve(path, '..', imp));
        }
        const node = statement.declaration ?? statement;
        if (node.type === 'ClassDeclaration' && identifier(node.id)) result.push(...describeClass(node, node.id.name));
        if (node.type === 'FunctionDeclaration' && identifier(node.id)) result.push(`operation ${node.id.name}`);
        if (node.type !== 'VariableDeclaration') continue;
        for (const binding of node.declarations) {
            const name = identifier(binding.id);
            if (!name) continue;
            if (binding.init?.type === 'ClassExpression') result.push(...describeClass(binding.init, name));
            else if (['FunctionExpression', 'ArrowFunctionExpression'].includes(binding.init?.type)) result.push(`operation ${name}`);
            else if (binding.init?.type === 'ObjectExpression') {
                result.push(`object ${name}`);
                for (const property of binding.init.properties) {
                    const key = identifier(property.key);
                    if (key && !property.computed) result.push(`${property.method ? 'operation' : 'field'} ${name}.${key}`);
                }
            } else result.push(`binding ${name}`);
        }
    }
    return { result, edges };
}

/** Renders a stable architecture inventory and checks it without mutating files in check mode. */
function main(root, mode) {
    if (!root || !['write', 'check'].includes(mode)) throw new Error('Usage: generate-javascript-inventory.cjs <root> <write|check>');
    const display = path => relative(root, path).split(sep).join('/');
    const parser = existingParser();
    const hosts = ['main.js', 'preload.js', 'desktop-live-host.js', 'desktop-live-transfer.js', 'desktop-stream-proxy.js', 'desktop-vod-host.js'];
    const paths = [...hosts.map(path => join(root, path)), ...sourceFiles(join(root, 'app/src/main/assets/main'))];
    paths.sort((a, b) => display(a) < display(b) ? -1 : display(a) > display(b) ? 1 : 0);
    const owned = new Set(paths);
    const output = [
        '# IVIDS: generated JavaScript architecture inventory', '',
        'Parsed from the browser assets and Electron hosts. Lists declared top-level bindings, classes, direct members and local ES imports; inferred types, dynamic calls, CommonJS requires and runtime cardinalities are not asserted. Does not read HTML/CSS or output initializers/credentials.', '',
        '[Kotlin inventory](EERD-GENERATED.md) · [Android Java inventory](EERD-JAVA.md) · [Logical EERD](EERD.md)', '',
    ];
    for (const path of paths) {
        const type = hosts.includes(display(path)) ? 'script' : 'module';
        const tree = parser.parse(readFileSync(path, 'utf8'), { ecmaVersion: 'latest', sourceType: type, allowHashBang: true });
        const { result, edges } = inventory(tree, path, owned);
        output.push(`## [${display(path)}](../${display(path)})`, '', ...result.map(item => `- \`${item}\``));
        for (const target of edges) output.push(`- imports [${display(target)}](../${display(target)})`);
        output.push('');
    }
    const document = join(root, 'docs/EERD-JAVASCRIPT.md');
    const text = output.join('\n');
    if (mode === 'write') writeFileSync(document, text, 'utf8');
    else if (readFileSync(document, 'utf8').replace(/\r\n/g, '\n') !== text) throw new Error('EERD-JAVASCRIPT.md is stale; run :composeApp:generateSourceEerd.');
    console.log(`IVIDS architecture: ${paths.length} JavaScript modules parsed`);
}

main(process.argv[2] && resolve(process.argv[2]), process.argv[3]);
