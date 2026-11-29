import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/** Minimal JUnit-style runner: instantiates each class, runs every @Test method. */
public final class MiniRunner {
    public static void main(String[] args) throws Exception {
        int passed = 0;
        int failed = 0;
        for (String className : args) {
            Class<?> testClass = Class.forName(className);
            for (Method method : testClass.getDeclaredMethods()) {
                if (!method.isAnnotationPresent(org.junit.Test.class)) continue;
                Object instance = testClass.getDeclaredConstructor().newInstance();
                method.setAccessible(true);
                String label = testClass.getSimpleName() + "." + method.getName();
                try {
                    method.invoke(instance);
                    passed++;
                    System.out.println("PASS " + label);
                } catch (InvocationTargetException e) {
                    failed++;
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    System.out.println("FAIL " + label + ": " + cause);
                    for (StackTraceElement el : cause.getStackTrace()) {
                        if (el.getClassName().startsWith("com.bbbot")
                                || el.getClassName().equals("MiniRunner")) {
                            System.out.println("    at " + el);
                        }
                    }
                }
            }
        }
        System.out.println("----");
        System.out.println("passed=" + passed + " failed=" + failed);
        if (failed > 0) System.exit(1);
    }
}
