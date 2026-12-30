/** Binds a native settings save to the profile that opened the catalog. */
export class CatalogSettingsHandoff {
    #sequence = 0;
    #pending = null;

    /** Opens a fresh revision while retaining the private settings key in the owner. */
    begin(ownerKey) {
        const revision = ++this.#sequence;
        this.#pending = { revision, ownerKey };
        return revision;
    }

    /** Claims the matching revision once, only if its owner still matches the active profile. */
    claim(revision, currentOwnerKey) {
        const pending = this.#pending;
        if (!pending || pending.revision !== revision) return false;
        this.#pending = null;
        return pending.ownerKey === currentOwnerKey;
    }
}
