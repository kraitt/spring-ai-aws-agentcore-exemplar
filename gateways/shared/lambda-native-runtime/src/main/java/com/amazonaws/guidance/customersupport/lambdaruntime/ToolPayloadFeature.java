package com.amazonaws.guidance.customersupport.lambdaruntime;

import org.graalvm.nativeimage.hosted.Feature;
import org.graalvm.nativeimage.hosted.RuntimeReflection;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

/**
 * Makes the Lambda's own classes reflectively reachable in the native image, which is what lets
 * Jackson render a tool response.
 *
 * <p>Every tool returns records - an order, an inventory item, a knowledge base result - and
 * Jackson reads their components reflectively. native-image keeps only what it can prove is
 * reachable, and a reflective read proves nothing, so without this the binary builds cleanly and
 * then fails at the first invocation with "Unable to serialize response body".
 *
 * <p>Rather than list those types per Lambda in a metadata file, which silently goes stale the
 * first time a tool gains a payload type, this registers every class the module itself compiled.
 * The discriminator is that a module's own output is on the image class path as a directory,
 * while its dependencies are jars; their metadata comes from the GraalVM reachability repository
 * instead. These are functions of a few dozen classes, so registering all of them costs a
 * negligible amount of image size and nothing at runtime.
 *
 * <p>Enabled per Lambda with {@code --features} in the {@code native} Maven profile; nothing
 * loads it otherwise, including this module's own tests.
 */
public final class ToolPayloadFeature implements Feature {

  private static final String CLASS_SUFFIX = ".class";

  @Override
  public void beforeAnalysis(final BeforeAnalysisAccess access) {
    for (Path entry : access.getApplicationClassPath()) {
      if (Files.isDirectory(entry)) {
        classNames(entry).forEach(name -> register(access, name));
      }
    }
  }

  private static List<String> classNames(final Path root) {
    try (Stream<Path> tree = Files.walk(root)) {
      return tree.filter(path -> path.getFileName().toString().endsWith(CLASS_SUFFIX))
          .map(path -> root.relativize(path).toString())
          .map(path -> path.substring(0, path.length() - CLASS_SUFFIX.length()))
          .map(path -> path.replace(java.io.File.separatorChar, '.'))
          .toList();
    } catch (IOException e) {
      throw new UncheckedIOException("Unable to scan compiled classes under " + root, e);
    }
  }

  /**
   * Registers one type for both halves of what Jackson does: the {@code registerAll} calls make
   * the members visible to a reflective <em>query</em> such as {@code getDeclaredMethods}, which
   * is how a serializer discovers properties, and passing the members themselves makes them
   * <em>callable</em>. Registering only the first half gets as far as building the serializer
   * and then fails on the first accessor call.
   */
  private static void register(final BeforeAnalysisAccess access, final String className) {
    Class<?> type = access.findClassByName(className);
    if (type == null) {
      return;
    }
    RuntimeReflection.register(type);
    RuntimeReflection.registerAllDeclaredConstructors(type);
    RuntimeReflection.registerAllDeclaredFields(type);
    RuntimeReflection.registerAllDeclaredMethods(type);
    RuntimeReflection.registerAllRecordComponents(type);
    RuntimeReflection.register(type.getDeclaredConstructors());
    RuntimeReflection.register(type.getDeclaredMethods());
    RuntimeReflection.register(type.getDeclaredFields());
  }
}
