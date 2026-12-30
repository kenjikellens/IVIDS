import { CloudLibrarySnapshot as Snapshot } from './cloud-library-snapshot.js';

/** Performs a deterministic three-way merge. Never guesses a winner for conflicting edits. */
export class CloudLibraryMerge {
    merge(base, local, remote) {
        const conflicts = [];
        const result = {};
        const choose = (path, old, left, right, combine) => {
            if (Snapshot.equal(left, right)) return left;
            if (Snapshot.equal(left, old)) return right;
            if (Snapshot.equal(right, old)) return left;
            if (combine && left !== undefined && right !== undefined) return combine(path, old, left, right);
            conflicts.push(path);
            return undefined;
        };
        const object = (path, old, left, right) => {
            const value = {};
            for (const key of new Set([...Object.keys(old || {}), ...Object.keys(left), ...Object.keys(right)])) {
                const next = choose(path + '/' + key, old?.[key], left[key], right[key]);
                if (next !== undefined) value[key] = next;
            }
            return value;
        };
        const collection = (identity, combineRow) => (path, old = [], left, right) => {
            if ((!left.length || !right.length) && !Snapshot.equal(left, right)) {
                conflicts.push(path + '/clear');
                return [];
            }
            const ids = rows => rows.map(identity);
            const map = rows => new Map(rows.map(row => [identity(row), row]));
            const baseMap = map(old), leftMap = map(left), rightMap = map(right);
            const rows = new Map();
            for (const key of new Set([...baseMap.keys(), ...leftMap.keys(), ...rightMap.keys()])) {
                const next = choose(path + '/' + key, baseMap.get(key), leftMap.get(key), rightMap.get(key),
                    baseMap.has(key) ? combineRow : null);
                if (next !== undefined) rows.set(key, next);
            }
            // Only compare the ordering of original rows still present on both devices.
            const common = new Set(ids(old).filter(key => rows.has(key) && leftMap.has(key) && rightMap.has(key)));
            const filter = list => ids(list).filter(key => common.has(key));
            const before = filter(old), leftOrder = filter(left), rightOrder = filter(right);
            const leftChanged = !Snapshot.equal(before, leftOrder), rightChanged = !Snapshot.equal(before, rightOrder);
            if (leftChanged && rightChanged && !Snapshot.equal(leftOrder, rightOrder)) conflicts.push(path + '/order');
            else if (!leftChanged && !rightChanged) {
                // Simultaneous insertion of the same row at different positions is ambiguous.
                const added = ids(left).filter(key => !baseMap.has(key) && rightMap.has(key) && rows.has(key));
                const anchor = (list, key) => {
                    const order = ids(list);
                    return order.slice(0, order.indexOf(key)).filter(id => common.has(id)).at(-1) ?? null;
                };
                if (added.some(key => anchor(left, key) !== anchor(right, key))) conflicts.push(path + '/order');
            }
            const primary = rightChanged && !leftChanged ? ids(right) : ids(left);
            const secondary = rightChanged && !leftChanged ? ids(left) : ids(right);
            const order = primary.filter(key => rows.has(key));
            // Insert other-device additions relative to their closest surviving neighbor.
            for (let i = 0; i < secondary.length; i++) {
                const key = secondary[i];
                if (!rows.has(key) || order.includes(key)) continue;
                const preceding = secondary.slice(0, i).reverse().find(id => order.includes(id));
                const following = secondary.slice(i + 1).find(id => order.includes(id));
                if (preceding !== undefined) order.splice(order.indexOf(preceding) + 1, 0, key);
                else if (following !== undefined) order.splice(order.indexOf(following), 0, key);
                else order.push(key);
            }
            return order.map(key => rows.get(key));
        };
        const entries = collection(Snapshot.mediaId, object);
        const playlistRow = (path, old, left, right) => {
            const value = object(path, { ...old, items: undefined }, { ...left, items: undefined }, { ...right, items: undefined });
            value.items = choose(path + '/items', old.items, left.items, right.items, entries);
            return value;
        };
        const strategies = {
            playlists: collection(row => row.id, playlistRow),
            recentlyWatched: entries,
            preferences: object
        };
        for (const field of Snapshot.fields) {
            // A missing root collection is uninitialized, never an implicit clear.
            const next = choose(field, base[field], local[field] ?? base[field], remote[field] ?? base[field], strategies[field]);
            if (next !== undefined) result[field] = next;
        }
        if (conflicts.length) return { conflicts: [...new Set(conflicts)].sort() };
        try { return { snapshot: Snapshot.normalize(result), conflicts: [] }; }
        catch { return { conflicts: ['collection-limit-or-invalid'] }; }
    }
}
