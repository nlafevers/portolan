package com.portolan.app.domain.pdf

/** A PDF that cannot be read because it is malformed. */
open class PdfException(message: String) : RuntimeException(message)

/** A well-formed PDF that uses a feature Portolan does not support (e.g. encryption). */
class UnsupportedPdfException(message: String) : PdfException(message)
