package ditto.ide.image;

import ditto.ide.library.AnalysisServer;
import org.graalvm.nativeimage.IsolateThread;
import org.graalvm.nativeimage.UnmanagedMemory;
import org.graalvm.nativeimage.c.function.CEntryPoint;
import org.graalvm.nativeimage.c.type.CCharPointer;
import org.graalvm.nativeimage.c.type.CCharPointerPointer;
import org.graalvm.nativeimage.c.type.CTypeConversion;
import org.graalvm.word.WordFactory;

/** The library's functions, each with the thread it is called on as graal_attach_thread gives it (ditto-ide's AnalysisLibrary.native.kt). */
final class AnalysisLibrary {
    private static byte[] bytes(CCharPointer at, int size) {
        byte[] bytes = new byte[size];
        CTypeConversion.asByteBuffer(at, size).get(bytes);
        return bytes;
    }

    /** 0 once the library is ready for calls. */
    @CEntryPoint(name = "ditto_analysis_start")
    static int start(IsolateThread thread, CCharPointer properties, int size) {
        try {
            AnalysisServer.start(bytes(properties, size));
            return 0;
        } catch (Throwable failure) {
            failure.printStackTrace();
            return 1;
        }
    }

    /** The size of the reply, which is put at `reply` for the caller to free; it is null where there is no memory for one. */
    @CEntryPoint(name = "ditto_analysis_call")
    static int call(IsolateThread thread, CCharPointer message, int size, CCharPointerPointer reply) {
        reply.write(WordFactory.nullPointer());
        try {
            byte[] bytes = AnalysisServer.call(bytes(message, size));
            CCharPointer at = UnmanagedMemory.malloc(Math.max(1, bytes.length));
            CTypeConversion.asByteBuffer(at, bytes.length).put(bytes);
            reply.write(at);
            return bytes.length;
        } catch (Throwable failure) {
            return 0;
        }
    }

    @CEntryPoint(name = "ditto_analysis_free")
    static void free(IsolateThread thread, CCharPointer reply) {
        UnmanagedMemory.free(reply);
    }

    @CEntryPoint(name = "ditto_analysis_cancel")
    static void cancel(IsolateThread thread, long id) {
        try {
            AnalysisServer.cancel(id);
        } catch (Throwable failure) {
            // It goes on to its end, and no one reads its reply.
        }
    }

    @CEntryPoint(name = "ditto_analysis_leave")
    static void leave(IsolateThread thread) {
        try {
            AnalysisServer.leave();
        } catch (Throwable failure) {
            // What it holds stays held.
        }
    }
}
