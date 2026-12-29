package ditto.ide.image;

import com.oracle.svm.core.annotate.Substitute;
import com.oracle.svm.core.annotate.TargetClass;
import org.jetbrains.kotlin.com.intellij.pom.PomModelAspect;
import org.jetbrains.kotlin.com.intellij.pom.tree.TreeAspect;

/** ktlint makes a TreeAspect past its constructor, as Java's serialization does, which GraalVM can't; that constructor does nothing. */
@TargetClass(className = "com.pinterest.ktlint.rule.engine.core.api.FormatPomModel")
final class KtlintTreeAspect {
    @Substitute
    public PomModelAspect getModelAspect(Class<?> aspect) {
        return aspect == TreeAspect.class ? new TreeAspect() : null;
    }
}
