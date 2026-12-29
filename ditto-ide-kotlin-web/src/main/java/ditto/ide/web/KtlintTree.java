package ditto.ide.web;

import com.oracle.svm.core.annotate.Substitute;
import com.oracle.svm.core.annotate.TargetClass;
import org.jetbrains.kotlin.com.intellij.pom.PomModelAspect;
import org.jetbrains.kotlin.com.intellij.pom.tree.TreeAspect;

/** What ktlint changes a file's tree through. It makes one as Java makes an object it reads from a file, which an image does for Serializable classes only. */
@TargetClass(className = "com.pinterest.ktlint.rule.engine.core.api.FormatPomModel")
final class KtlintTree {
    @Substitute
    public PomModelAspect getModelAspect(Class<?> aspect) { return aspect == TreeAspect.class ? new TreeAspect() : null; }
}
