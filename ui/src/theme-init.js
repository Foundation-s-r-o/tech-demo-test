// Loaded as a blocking script from index.html, before the first paint (an external file, so that
// the Content-Security-Policy script-src 'self' needs no inline exception).
// Set the color mode before first paint to avoid a flash of the wrong
// theme. Persisted choice wins; system preference is the first-visit
// default. persistService JSON-encodes values, hence the quote strip.
(function () {
    var theme
    try {
        var stored = localStorage.getItem('fndt-theme')
        if (stored) {
            theme = stored.replace(/"/g, '')
        }
    } catch { /* storage unavailable */ }
    if (theme !== 'light' && theme !== 'dark') {
        theme = window.matchMedia('(prefers-color-scheme: dark)').matches
            ? 'dark'
            : 'light'
    }
    document.documentElement.dataset.bsTheme = theme
})()
