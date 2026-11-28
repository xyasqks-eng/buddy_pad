package app.buddy.assistant;

final class DocumentPaneWidth {
    private DocumentPaneWidth() {}

    /** Zero means the available space calls for a full-width view. */
    static int resolve(int available, int minimumPreview, int minimumChat, int requested) {
        int maximumPreview = available - minimumChat;
        return maximumPreview < minimumPreview ? 0 : Math.max(minimumPreview, Math.min(requested, maximumPreview));
    }
}
