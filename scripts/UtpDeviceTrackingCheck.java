import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.Map;
import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.engine.UniqueId;
import org.junit.platform.engine.support.descriptor.AbstractTestDescriptor;
import org.junit.platform.engine.support.descriptor.EngineDescriptor;
import org.junit.platform.launcher.TestIdentifier;

/** Checks the actual UTP listener shipped with the Android Gradle plugin. */
public class UtpDeviceTrackingCheck {
    public static void main(String[] args) throws Exception {
        Class<?> type = Class.forName("com.android.tools.utp.gradle.DeviceTrackingListener");
        Constructor<?> constructor = type.getDeclaredConstructor();
        constructor.setAccessible(true);
        Method started = type.getDeclaredMethod("executionStarted", TestIdentifier.class);
        Method finished = type.getDeclaredMethod(
                "executionFinished", TestIdentifier.class, TestExecutionResult.class);
        Method results = type.getDeclaredMethod("getPerDeviceAllTestsPassed");
        for (Method method : new Method[] {started, finished, results}) {
            method.setAccessible(true);
        }
        for (String serial : new String[] {
                "usb-device", "adb-device._adb-tls-connect._tcp", "192.0.2.1:8888", "[2001:db8::1]:8888"
        }) {
            Object listener = constructor.newInstance();
            UniqueId device = UniqueId.forEngine("android-test-engine").append("device", serial);
            started.invoke(listener, TestIdentifier.from(new EngineDescriptor(device, "device")));
            TestIdentifier test = TestIdentifier.from(new AbstractTestDescriptor(device.append("test", "example"), "example") {
                @Override public Type getType() { return Type.TEST; }
            });
            started.invoke(listener, test);
            finished.invoke(listener, test, TestExecutionResult.successful());
            require(results, listener, serial, true);
            finished.invoke(listener, test, TestExecutionResult.failed(new AssertionError("intentional failure")));
            require(results, listener, serial, false);
            finished.invoke(listener, test, TestExecutionResult.successful());
            require(results, listener, serial, false);
            System.out.println(serial + ": success=true, intentional failure=false");
        }
        System.out.println("UTP device tracking passed for USB, mDNS, IPv4 and IPv6 serials.");
    }

    private static void require(Method results, Object listener, String serial, boolean expected) throws Exception {
        Map<?, ?> values = (Map<?, ?>) results.invoke(listener);
        if (!Boolean.valueOf(expected).equals(values.get(serial))) {
            throw new AssertionError(serial + ": expected " + expected + ", recorded " + values);
        }
    }
}
