package dev.networked.selftest;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.FunctionGameTestInstance;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestData;
import net.minecraft.gametest.framework.TestEnvironmentDefinition;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.registries.RegisterEvent;

/** Registers every method that is marked with {@link GameTest}, and each batch as an environment of its own. */
final class GameTests {
    static final String NAMESPACE = "networkedselftest";

    private static final Identifier EMPTY_STRUCTURE = id("empty");

    private GameTests() {}

    static void registerFunctions(RegisterEvent event) {
        event.register(Registries.TEST_ENVIRONMENT_DEFINITION_TYPE, registry -> registry.register(id("without_claims"), WithoutClaims.CODEC));

        event.register(Registries.TEST_FUNCTION, registry -> {
            for (Method method : methods()) {
                registry.register(idOf(method), helper -> run(method, helper));
            }
        });
    }

    static void registerTests(RegisterGameTestsEvent event) {
        Map<String, Holder<TestEnvironmentDefinition<?>>> batches = new HashMap<>();

        for (Method method : methods()) {
            GameTest settings = method.getAnnotation(GameTest.class);
            Holder<TestEnvironmentDefinition<?>> batch = batches.computeIfAbsent(settings.batch(), name -> registerBatch(event, name));
            ResourceKey<Consumer<GameTestHelper>> function = ResourceKey.create(Registries.TEST_FUNCTION, idOf(method));
            TestData<Holder<TestEnvironmentDefinition<?>>> data = new TestData<>(batch, EMPTY_STRUCTURE, settings.timeoutTicks(), 0, true);

            event.registerTest(idOf(method), new FunctionGameTestInstance(function, data));
        }
    }

    private static Holder<TestEnvironmentDefinition<?>> registerBatch(RegisterGameTestsEvent event, String name) {
        if (name.equals(ClaimGameTests.VANILLA)) {
            return event.registerEnvironment(id(name), WithoutClaims.INSTANCE);
        }

        return event.registerEnvironment(id(name));
    }

    private static List<Method> methods() {
        return classes().stream()
                .flatMap(tests -> Arrays.stream(tests.getDeclaredMethods()))
                .filter(method -> method.isAnnotationPresent(GameTest.class))
                .toList();
    }

    private static List<Class<?>> classes() {
        List<Class<?>> classes = new ArrayList<>(List.of(
                ClaimGameTests.class,
                ClaimSmokeTests.class,
                LaneGameTests.class,
                MenuTests.class,
                MiningGameTests.class,
                RegressionTests.class));

        // Only makes sense, and only loads, together with the other mod.
        if (ModList.get().isLoaded("ftbultimine")) {
            classes.add(UltimineTests.class);
        }

        return classes;
    }

    private static void run(Method method, GameTestHelper helper) {
        try {
            method.invoke(null, helper);
        } catch (InvocationTargetException exception) {
            throw exception.getCause() instanceof RuntimeException cause ? cause : new IllegalStateException(exception.getCause());
        } catch (IllegalAccessException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static Identifier idOf(Method method) {
        String name = method.getDeclaringClass().getSimpleName() + "." + method.getName();
        return id(name.toLowerCase(Locale.ROOT));
    }

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(NAMESPACE, path);
    }
}
