/**
 * SettingsCategoryNavigator
 * =========================
 * Manages YouTube-style mobile Settings category drill-down inside the shared
 * #advanced-settings-modal by safely reparenting live .settings-section nodes without ID duplication.
 */
export class SettingsCategoryNavigator {
    /**
     * Initializes the category navigator with host container and shared modal element references.
     *
     * @param {HTMLElement|null} containerEl - Root .settings-container holding category sections.
     * @param {HTMLElement|null} modalEl - Shared grouped-list modal dialog element.
     * @param {HTMLElement|null} modalTitleEl - Modal heading element displaying the category title.
     * @param {HTMLElement|null} modalBodyEl - Modal body slot receiving the active category section.
     */
    constructor(containerEl, modalEl, modalTitleEl, modalBodyEl) {
        this.containerEl = containerEl;
        this.modalEl = modalEl;
        this.modalTitleEl = modalTitleEl;
        this.modalBodyEl = modalBodyEl;
        this._activeSection = null;
        this._anchorComment = null;
        this._activeCategoryId = null;
    }

    /**
     * Moves the target category section into the shared submenu modal and updates the header title.
     * Restores any previously active section first so DOM anchors remain consistent.
     *
     * @param {string} sectionId - DOM id of the .settings-section to display in the submenu.
     * @param {string} titleText - Localized category title shown in the submenu top header.
     * @returns {boolean} True when the section was located and mounted into the modal body.
     */
    openCategory(sectionId, titleText) {
        if (!sectionId || !this.modalBodyEl) return false;
        this.restoreActiveSection();

        const section = document.getElementById(sectionId);
        if (!section || !section.parentNode) return false;

        const anchor = document.createComment(`settings-anchor:${sectionId}`);
        section.parentNode.insertBefore(anchor, section);

        this._activeSection = section;
        this._anchorComment = anchor;
        this._activeCategoryId = sectionId;

        if (this.modalTitleEl) {
            this.modalTitleEl.textContent = titleText || '';
        }
        this.modalBodyEl.appendChild(section);
        return true;
    }

    /**
     * Restores the currently mounted category section back to its original position in .settings-container.
     * Safely removes the temporary placeholder comment anchor when restoration completes.
     */
    restoreActiveSection() {
        if (this._activeSection && this._anchorComment && this._anchorComment.parentNode) {
            this._anchorComment.parentNode.insertBefore(this._activeSection, this._anchorComment);
            this._anchorComment.parentNode.removeChild(this._anchorComment);
        }
        this._activeSection = null;
        this._anchorComment = null;
        this._activeCategoryId = null;
    }

    /**
     * Restores any mounted section and releases DOM references when leaving the Settings page.
     */
    destroy() {
        this.restoreActiveSection();
        this.containerEl = null;
        this.modalEl = null;
        this.modalTitleEl = null;
        this.modalBodyEl = null;
    }
}
