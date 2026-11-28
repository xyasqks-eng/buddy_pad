# Chat document preview implementation plan

**Goal** Add a local, resizable document preview to the full-screen chat activity.

**Architecture** Open the same local attachment from the draft or thread. Render PDF with the platform and current Office formats from their package contents. Keep the preview and chat layout in the activity, with a full-width view for narrow screens.

- [x] Exercise package safety, slide order and layout boundaries with JVM fixtures.
- [x] Implement local parsing, native PDF and slide rendering, and a read-only Word view.
- [x] Wire the viewer to files in the thread, draft and document picker. Verify navigation, resizing, quoting and cleanup.
- [x] Run the document and helper tests, build the unsigned APK, and check its package.
- [ ] Verify the existing release signature and test the preview in Android.
