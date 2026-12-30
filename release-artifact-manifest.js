// Electron's patched fs treats app.asar as a virtual directory, not the physical archive.
// Bypass that interpretation only for the byte inventory, without changing global FS semantics.
const fs = process.versions.electron ? require('original-fs') : require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');

/** Reproducible, ordered content inventory; never follows links or records local secrets. */
class ReleaseArtifactManifest {
    static digest(bytes) { return crypto.createHash('sha256').update(bytes).digest('hex'); }
    static file(filename) {
        const stat = fs.lstatSync(filename);
        if (!stat.isFile() || stat.isSymbolicLink()) throw new Error('Artifact must be a regular file');
        return { bytes: stat.size, sha256: this.digest(fs.readFileSync(filename)) };
    }
    static tree(root, include = () => true) {
        const rows = [];
        const walk = (directory, prefix = '') => {
            for (const name of fs.readdirSync(directory).sort()) {
                const relative = prefix + name;
                if (!include(relative)) continue;
                const filename = path.join(directory, name);
                const stat = fs.lstatSync(filename);
                if (stat.isSymbolicLink()) throw new Error('Release inventory refuses symlinks: ' + relative);
                if (stat.isDirectory()) walk(filename, relative + '/');
                else rows.push({ path: relative, ...this.file(filename) });
            }
        };
        walk(root);
        return rows;
    }
    static treeDigest(root) { return this.digest(JSON.stringify(this.tree(root))); }
}

module.exports = { ReleaseArtifactManifest };
