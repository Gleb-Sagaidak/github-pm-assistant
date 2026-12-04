package cz.cvut.pmassistant.github;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Remembers GitHub answers for the duration of <em>one agent run</em> and is then thrown away. Tools ask for
 * the same labels, collaborators or issue list many times in a run; a global cache would serve stale data,
 * while this one starts empty so every run begins with fresh data, and the snapshot a suggestion was based on is
 * exactly what the run saw.
 * <p>
 * A loader must not use the same cache itself, and a loader that throws leaves nothing behind.
 */
public final class RunScopedCache {

	/** A method whose answer must be fresh on every call, such as a permission that guards an approval. */
	@Target(ElementType.METHOD)
	@Retention(RetentionPolicy.RUNTIME)
	public @interface Fresh {
	}

	private final ConcurrentHashMap<Object, Object> entries = new ConcurrentHashMap<>();

	/** The remembered value for {@code key}, loading and remembering it on first use. */
	@SuppressWarnings("unchecked")
	public <T> T get(Object key, Supplier<T> loader) {
		return (T) entries.computeIfAbsent(key, k -> loader.get());
	}

	/**
	 * {@code target} seen through this cache: the first call of a method with given arguments goes to
	 * {@code target}, a repeat is answered from here. A list is remembered as an unmodifiable copy, because the same
	 * list is handed to every caller. A method marked {@link Fresh} always goes to {@code target}.
	 *
	 * @param type the interface to remember the answers of, such as {@link GitHubReader}
	 */
	@SuppressWarnings("unchecked")
	public <T> T remember(Class<T> type, T target) {
		return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type }, (proxy, method, args) -> {
			if (method.getDeclaringClass() == Object.class || method.isAnnotationPresent(Fresh.class)) {
				return call(method, target, args);
			}
			List<Object> key = List.of(method, args == null ? List.of() : Arrays.asList(args));
			return get(key, () -> {
				Object answer = call(method, target, args);
				return answer instanceof List<?> list ? List.copyOf(list) : answer;
			});
		});
	}

	private static Object call(Method method, Object target, Object[] args) {
		try {
			return method.invoke(target, args);
		}
		catch (InvocationTargetException e) {
			if (e.getCause() instanceof RuntimeException failure) {
				throw failure;
			}
			if (e.getCause() instanceof Error error) {
				throw error;
			}
			throw new IllegalStateException(e.getCause());
		}
		catch (IllegalAccessException e) {
			throw new IllegalStateException(e);
		}
	}

	public int size() {
		return entries.size();
	}
}
