package ditto.ide.image;

import org.graalvm.nativeimage.hosted.Feature;
import org.graalvm.nativeimage.hosted.RuntimeReflection;

/** ktlint has the compiler make its logger from a class, which a native image has to be told of. */
public final class KtlintFeature implements Feature {
    @Override
    public void beforeAnalysis(BeforeAnalysisAccess access) {
        var logger = access.findClassByName("com.pinterest.ktlint.rule.engine.core.api.LoggerFactory");
        RuntimeReflection.register(logger);
        RuntimeReflection.register(logger.getDeclaredConstructors());
    }
}
