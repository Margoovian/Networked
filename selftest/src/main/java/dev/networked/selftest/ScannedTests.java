package dev.networked.selftest;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.BeforeBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestBatch;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.server.level.ServerLevel;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.forgespi.language.ModFileScanData;
import net.minecraftforge.forgespi.language.ModFileScanData.AnnotationData;

/**
 * Reads the annotations of the game tests from the class files. The game cannot do that itself in a released jar: the build
 * gives {@link GameTest}'s elements their released names in all code, but not where the annotation is used.
 */
final class ScannedTests {
    /** Every test uses this one. */
    private static final String STRUCTURE = "networkedselftest:empty";

    private static final int DEFAULT_TIMEOUT_TICKS = 100;

    private final Map<String, List<TestFunction>> tests = new LinkedHashMap<>();
    private final Map<String, Consumer<ServerLevel>> beforeBatch = new LinkedHashMap<>();
    private final Map<String, Consumer<ServerLevel>> afterBatch = new LinkedHashMap<>();

    static List<GameTestBatch> batchesOf(List<Class<?>> testClasses) {
        ScannedTests scanned = new ScannedTests();
        ModFileScanData scan = ModList.get().getModFileById("networkedselftest").getFile().getScanResult();

        for (AnnotationData annotation : scan.getAnnotations()) {
            for (Class<?> testClass : testClasses) {
                if (annotation.clazz().getClassName().equals(testClass.getName())) {
                    scanned.add(testClass, annotation);
                }
            }
        }

        return scanned.batches();
    }

    private void add(Class<?> testClass, AnnotationData annotation) {
        String type = annotation.annotationType().getClassName();
        String batch = (String) annotation.annotationData().get("batch");

        if (type.equals(GameTest.class.getName())) {
            this.tests.computeIfAbsent(batch, name -> new ArrayList<>()).add(testOf(testClass, annotation, batch));
        } else if (type.equals(BeforeBatch.class.getName())) {
            this.beforeBatch.put(batch, callerOf(testClass, annotation, ServerLevel.class));
        } else if (type.equals(AfterBatch.class.getName())) {
            this.afterBatch.put(batch, callerOf(testClass, annotation, ServerLevel.class));
        }
    }

    private List<GameTestBatch> batches() {
        List<GameTestBatch> batches = new ArrayList<>();
        this.tests.forEach((name, functions) ->
                batches.add(new GameTestBatch(name, functions, this.beforeBatch.get(name), this.afterBatch.get(name))));

        return batches;
    }

    private static TestFunction testOf(Class<?> testClass, AnnotationData annotation, String batch) {
        int timeoutTicks = (int) annotation.annotationData().getOrDefault("timeoutTicks", DEFAULT_TIMEOUT_TICKS);
        Consumer<GameTestHelper> test = callerOf(testClass, annotation, GameTestHelper.class);

        return new TestFunction(batch, methodName(annotation), STRUCTURE, timeoutTicks, 0, true, test);
    }

    private static <T> Consumer<T> callerOf(Class<?> testClass, AnnotationData annotation, Class<T> parameter) {
        Method method;

        try {
            method = testClass.getDeclaredMethod(methodName(annotation), parameter);
        } catch (NoSuchMethodException exception) {
            throw new IllegalStateException(exception);
        }

        return argument -> call(method, argument);
    }

    private static void call(Method method, Object argument) {
        try {
            method.invoke(null, argument);
        } catch (InvocationTargetException exception) {
            // The game recognises a failed test by the type of its exception.
            if (exception.getCause() instanceof RuntimeException cause) {
                throw cause;
            }

            throw new IllegalStateException(exception.getCause());
        } catch (IllegalAccessException exception) {
            throw new IllegalStateException(exception);
        }
    }

    /** The scan gives the name together with the parameters. */
    private static String methodName(AnnotationData annotation) {
        String member = annotation.memberName();
        return member.substring(0, member.indexOf('('));
    }
}
