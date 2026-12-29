package ditto.ide.image;

import com.oracle.svm.core.annotate.Substitute;
import com.oracle.svm.core.annotate.TargetClass;
import ditto.ide.code.kotlin.Ktlint;
import ditto.ide.code.kotlin.KtlintEngine;

/** ktlint's engine, whose classes are linked to the Kotlin compiler as the image is made (Linked.java), not as it runs. */
@TargetClass(className = "ditto.ide.code.kotlin.KtlintEngine$Companion")
final class LinkedKtlint {
    @Substitute
    public KtlintEngine make() {
        return new Ktlint();
    }
}
