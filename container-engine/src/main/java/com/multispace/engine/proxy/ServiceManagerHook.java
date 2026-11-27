package com.multispace.engine.proxy;

import android.os.IBinder;
import android.os.IInterface;
import android.util.Log;

import com.multispace.engine.compat.ReflectUtils;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.Map;

/**
 * Generic Binder ServiceManager.sCache proxy installer.
 * Replaces a cached system service IBinder with a dynamic proxy that intercepts queryLocalInterface()
 * and returns a proxied IInterface.
 */
public final class ServiceManagerHook {
    private static final String TAG = "MS_ServiceHook";

    private ServiceManagerHook() {}

    @SuppressWarnings("unchecked")
    public static boolean hookService(
            String serviceName,
            String stubClassName,
            ProxyFactory factory
    ) {
        try {
            Class<?> smClass = ReflectUtils.findClass("android.os.ServiceManager");
            if (smClass == null) return false;

            IBinder rawBinder = (IBinder) ReflectUtils.invokeStatic(
                    smClass, "getService", new Class<?>[]{String.class}, serviceName
            );
            if (rawBinder == null) {
                Log.w(TAG, "System service not found: " + serviceName);
                return false;
            }

            Class<?> stubClass = ReflectUtils.findClass(stubClassName);
            if (stubClass == null) return false;

            Object rawInterface = ReflectUtils.invokeStatic(
                    stubClass, "asInterface", new Class<?>[]{IBinder.class}, rawBinder
            );
            if (rawInterface == null) return false;

            Class<?>[] ifaces = rawInterface.getClass().getInterfaces();
            Object proxiedInterface = Proxy.newProxyInstance(
                    rawInterface.getClass().getClassLoader(),
                    ifaces,
                    factory.create(rawInterface)
            );

            IBinder proxyBinder = (IBinder) Proxy.newProxyInstance(
                    IBinder.class.getClassLoader(),
                    new Class<?>[]{IBinder.class},
                    (proxy, method, args) -> {
                        if ("queryLocalInterface".equals(method.getName())) {
                            return proxiedInterface;
                        }
                        try {
                            return method.invoke(rawBinder, args);
                        } catch (java.lang.reflect.InvocationTargetException e) {
                            throw e.getTargetException();
                        }
                    }
            );

            Map<String, IBinder> cache = (Map<String, IBinder>) ReflectUtils.getStaticFieldValue(smClass, "sCache");
            if (cache != null) {
                cache.put(serviceName, proxyBinder);
                Log.i(TAG, "Hooked ServiceManager[" + serviceName + "]");
                return true;
            }
        } catch (Throwable t) {
            Log.w(TAG, "Failed to hook service " + serviceName, t);
        }
        return false;
    }

    /**
     * Hooks an existing system service, OR if the device (e.g. Wi-Fi tablet / emulator without rild)
     * has no backing Binder for that service, synthesizes a virtual Binder implementing ifaceClassName
     * into ServiceManager.sCache so apps receive container-configured values instead of null.
     */
    @SuppressWarnings("unchecked")
    public static boolean hookOrSynthesizeService(
            String serviceName,
            String stubClassName,
            String ifaceClassName,
            ProxyFactory factory
    ) {
        if (hookService(serviceName, stubClassName, factory)) {
            return true;
        }
        try {
            Class<?> smClass = ReflectUtils.findClass("android.os.ServiceManager");
            Class<?> ifaceClass = ReflectUtils.findClass(ifaceClassName);
            if (smClass == null || ifaceClass == null || !ifaceClass.isInterface()) return false;

            final IBinder[] binderRef = new IBinder[1];
            final InvocationHandler delegate = factory.create(null);
            Object proxiedInterface = Proxy.newProxyInstance(
                    ifaceClass.getClassLoader(),
                    new Class<?>[]{ifaceClass},
                    (proxy, method, args) -> {
                        if ("asBinder".equals(method.getName())) {
                            return binderRef[0];
                        }
                        return delegate.invoke(proxy, method, args);
                    }
            );

            IBinder virtualBinder = (IBinder) Proxy.newProxyInstance(
                    IBinder.class.getClassLoader(),
                    new Class<?>[]{IBinder.class},
                    (proxy, method, args) -> {
                        String m = method.getName();
                        if ("queryLocalInterface".equals(m)) return proxiedInterface;
                        if ("isBinderAlive".equals(m) || "pingBinder".equals(m)) return true;
                        if ("getInterfaceDescriptor".equals(m)) return ifaceClassName;
                        if ("linkToDeath".equals(m)) return null;
                        if ("unlinkToDeath".equals(m)) return true;
                        if ("toString".equals(m)) return "VirtualBinder[" + serviceName + "]";
                        return defaultValue(method.getReturnType());
                    }
            );
            binderRef[0] = virtualBinder;

            Map<String, IBinder> cache = (Map<String, IBinder>) ReflectUtils.getStaticFieldValue(smClass, "sCache");
            if (cache != null) {
                cache.put(serviceName, virtualBinder);
                Log.i(TAG, "Synthesized virtual ServiceManager[" + serviceName + "]");
                return true;
            }
        } catch (Throwable t) {
            Log.w(TAG, "Failed to synthesize virtual service " + serviceName, t);
        }
        return false;
    }

    public static Object defaultValue(Class<?> retType) {
        if (retType == null || retType == void.class) return null;
        if (retType == boolean.class) return false;
        if (retType == byte.class) return (byte) 0;
        if (retType == short.class) return (short) 0;
        if (retType == int.class) return 0;
        if (retType == long.class) return 0L;
        if (retType == float.class) return 0f;
        if (retType == double.class) return 0d;
        if (retType == char.class) return '\0';
        return null;
    }

    public interface ProxyFactory {
        InvocationHandler create(Object rawInterface);
    }
}
