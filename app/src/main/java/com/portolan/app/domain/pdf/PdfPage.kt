package com.portolan.app.domain.pdf

/**
 * One page of a [PdfDocument]. [mediaBox] and [cropBox] are `[llx lly urx ury]` in default
 * user space (normalised so that ll < ur), inherited from ancestor page-tree nodes when the
 * page does not set them. [cropBox] defaults to [mediaBox]. [rotate] is 0, 90, 180 or 270.
 */
class PdfPage(
    val dict: PdfDict,
    val mediaBox: DoubleArray,
    val cropBox: DoubleArray,
    val rotate: Int,
) {
    override fun toString(): String =
        "PdfPage(mediaBox=${mediaBox.contentToString()}, cropBox=${cropBox.contentToString()}, rotate=$rotate)"
}
