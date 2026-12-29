package ditto.ide.web;

import com.oracle.svm.core.annotate.Substitute;
import com.oracle.svm.core.annotate.TargetClass;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.MemoryPoolMXBean;
import java.util.List;
import java.util.concurrent.RunnableScheduledFuture;
import java.util.concurrent.TimeUnit;

// A page's WebAssembly has one thread: what is given to another thread is run where it is given.

@TargetClass(className = "java.util.concurrent.ThreadPoolExecutor")
final class PoolOfNone {
    @Substitute
    public void execute(Runnable command) { command.run(); }
}

/** What is to be done later is never done: here that frees what was not used for a while. */
@TargetClass(className = "java.util.concurrent.ScheduledThreadPoolExecutor")
final class ScheduledPoolOfNone {
    @Substitute
    private void delayedExecute(RunnableScheduledFuture<?> task) {
        if (task.getDelay(TimeUnit.NANOSECONDS) <= 0) task.run();
    }
}

/** Dispatchers.Default and Dispatchers.IO. */
@TargetClass(className = "kotlinx.coroutines.scheduling.CoroutineScheduler")
final class CoroutinesOfOne {
    @Substitute
    public void dispatch(Runnable block, boolean waits, boolean fair) { block.run(); }
}

/** The class library may make one, and GraalVM can't build it here. */
@TargetClass(className = "java.lang.VirtualThread")
final class NoVirtualThread {
    @Substitute
    private void runContinuation() { throw new UnsupportedOperationException(); }
}

/** The browser keeps the memory: how much of it is used, and when it was last collected, no one can say. */
@TargetClass(className = "java.lang.management.ManagementFactory")
final class MemoryUnknown {
    @Substitute
    public static List<MemoryPoolMXBean> getMemoryPoolMXBeans() { return List.of(); }

    @Substitute
    public static List<GarbageCollectorMXBean> getGarbageCollectorMXBeans() { return List.of(); }
}
