import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.JavacTask;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaFileObject;
import javax.tools.ToolProvider;
import org.jetbrains.kotlin.cli.jvm.compiler.EnvironmentConfigFiles;
import org.jetbrains.kotlin.cli.jvm.compiler.KotlinCoreEnvironment;
import org.jetbrains.kotlin.com.intellij.openapi.util.Disposer;
import org.jetbrains.kotlin.com.intellij.psi.PsiErrorElement;
import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil;
import org.jetbrains.kotlin.config.CompilerConfiguration;
import org.jetbrains.kotlin.psi.*;

/** Projects the actual production Kotlin declaration graph into a deterministic Markdown and Mermaid inventory. */
public final class GenerateArchitecture {
    private record Member(String name, String kind, KtTypeReference type) {}
    private record Entity(String id, String qualifiedName, String group, KtFile file, KtClassOrObject node,
                          Path path, List<Member> members) {}
    private record Edge(Entity from, Entity to, String label, boolean inherits) {}
    private final Map<String, List<Entity>> byName = new TreeMap<>();
    private final List<Entity> entities = new ArrayList<>();
    private final List<Edge> edges = new ArrayList<>();

    /** Generates or verifies the project document without writing other files or evaluating source bodies. */
    public static void main(String[] args) throws Exception {
        if (args.length != 2 || !(args[1].equals("write") || args[1].equals("check"))) {
            throw new IllegalArgumentException("Usage: GenerateArchitecture <project root> <write|check>");
        }
        var root = Path.of(args[0]).toAbsolutePath().normalize();
        var generator = new GenerateArchitecture();
        String text = generator.render(root);
        publish(root.resolve("docs/EERD-GENERATED.md"), text, args[1]);
        publish(root.resolve("docs/EERD-JAVA.md"), javaInventory(root), args[1]);
        System.out.printf("IVIDS architecture: %d Kotlin types, %d declared members, %d verified syntax relationships%n",
            generator.entities.size(), generator.entities.stream().mapToInt(entity -> entity.members.size()).sum(),
            generator.edges.size());
    }

    /** Writes or verifies deterministic output without silently modifying it in check mode. */
    private static void publish(Path output, String text, String mode) throws Exception {
        if (mode.equals("write")) {
            if (!Files.exists(output) || !Files.readString(output).equals(text)) {
                Files.writeString(output, text, StandardCharsets.UTF_8);
            }
        } else if (!Files.exists(output) || !Files.readString(output).replace("\r\n", "\n").equals(text)) {
            throw new IllegalStateException(output.getFileName() + " is stale; run :composeApp:generateSourceEerd");
        }
    }

    /** Uses javac's parse-only tree API to inventory the Android Java host. */
    private static String javaInventory(Path root) throws Exception {
        var compiler = ToolProvider.getSystemJavaCompiler();
        var diagnostics = new DiagnosticCollector<JavaFileObject>();
        var out = new StringBuilder("# IVIDS: generated Android Java host inventory\n\n")
            .append("Parsed with the JDK AST by `:composeApp:generateSourceEerd`. Lists declared types, fields, methods and declared supertypes. Does not infer Java/Kotlin or runtime relationships, and never prints initializers.\n\n")
            .append("[Kotlin inventory](EERD-GENERATED.md) · [JavaScript inventory](EERD-JAVASCRIPT.md) · [Logical EERD](EERD.md)\n\n");
        try (var files = Files.walk(root.resolve("app/src/main/java"));
             var manager = compiler.getStandardFileManager(diagnostics, Locale.ROOT, StandardCharsets.UTF_8)) {
            var sources = files.filter(Files::isRegularFile).filter(path -> path.toString().endsWith(".java"))
                .sorted(Comparator.comparing(path -> relative(root, path))).toList();
            var task = (JavacTask) compiler.getTask(null, manager, diagnostics, List.of("-proc:none"), null,
                manager.getJavaFileObjectsFromPaths(sources));
            for (var unit : task.parse()) {
                Path path = Path.of(unit.getSourceFile().toUri());
                String prefix = unit.getPackageName() == null ? "" : unit.getPackageName() + ".";
                for (var declaration : unit.getTypeDecls()) javaType(out, declaration, prefix, relative(root, path));
            }
            if (diagnostics.getDiagnostics().stream().anyMatch(d -> d.getKind() == Diagnostic.Kind.ERROR))
                throw new IllegalStateException("Java AST parse failed; inspect the Android Java source syntax.");
        }
        return out.toString();
    }

    /** Prints only the declared shape of a Java type and its nested types. */
    private static void javaType(StringBuilder out, Tree declaration, String prefix, String path) {
        if (!(declaration instanceof ClassTree type)) return;
        String qualifiedName = prefix + type.getSimpleName();
        out.append("## `").append(qualifiedName).append("`\n\n[").append(type.getKind()).append("](../")
            .append(path).append(")\n\n");
        if (type.getExtendsClause() != null) out.append("- extends `").append(type.getExtendsClause()).append("`\n");
        for (var contract : type.getImplementsClause()) out.append("- declares supertype `").append(contract).append("`\n");
        for (var member : type.getMembers()) {
            if (member instanceof VariableTree field) out.append("- field `").append(field.getName()).append("` · `")
                .append(field.getType() == null ? "not declared" : field.getType()).append("`\n");
            if (member instanceof MethodTree method) {
                String parameters = method.getParameters().stream().map(parameter -> parameter.getName() + ": " + parameter.getType())
                    .reduce((a, b) -> a + ", " + b).orElse("");
                out.append("- operation `").append(method.getReturnType() == null ? type.getSimpleName() : method.getName())
                    .append('(').append(parameters).append(")` · `")
                    .append(method.getReturnType() == null ? "constructor" : method.getReturnType()).append("`\n");
            }
        }
        out.append('\n');
        for (var member : type.getMembers()) javaType(out, member, qualifiedName + ".", path);
    }

    /** Parses every production Kotlin source set in path order using the project's Kotlin parser. */
    private String render(Path root) throws Exception {
        var disposable = Disposer.newDisposable();
        try {
            var environment = KotlinCoreEnvironment.createForProduction(disposable, new CompilerConfiguration(),
                EnvironmentConfigFiles.JVM_CONFIG_FILES);
            var parser = new KtPsiFactory(environment.getProject(), false);
            try (var files = Files.walk(root.resolve("composeApp/src"))) {
                for (Path source : files.filter(Files::isRegularFile).filter(path -> path.toString().endsWith(".kt"))
                    .filter(path -> path.getParent().startsWith(root.resolve("composeApp/src")) &&
                        root.resolve("composeApp/src").relativize(path).getName(0).toString().endsWith("Main"))
                    .sorted(Comparator.comparing(path -> relative(root, path))).toList()) {
                    String code = Files.readString(source).replace("\r\n", "\n").replace('\r', '\n');
                    if (code.startsWith("\ufeff")) code = code.substring(1);
                    KtFile file = parser.createFile(source.getFileName().toString(), code);
                    PsiErrorElement syntax = PsiTreeUtil.findChildOfType(file, PsiErrorElement.class);
                    if (syntax != null) {
                        throw new IllegalStateException("Invalid Kotlin syntax: " + relative(root, source) +
                            ":" + (code.substring(0, syntax.getTextOffset()).lines().count() + 1) + " " + syntax.getErrorDescription());
                    }
                    addDeclarations(file.getDeclarations(), file, root.relativize(source));
                }
            }
            for (Entity entity : entities) relate(entity);
            return markdown();
        } finally {
            Disposer.dispose(disposable);
        }
    }

    /** Records named top-level and nested types, primary-constructor fields and direct declared members. */
    private void addDeclarations(List<KtDeclaration> declarations, KtFile file, Path path) {
        String packageName = file.getPackageFqName().asString();
        String group = packageName.replace("com.kenjigames.ivids", "");
        if (group.startsWith(".")) group = group.substring(1);
        for (var declaration : declarations) {
            if (!(declaration instanceof KtClassOrObject node) || node.getFqName() == null) continue;
            var members = new ArrayList<Member>();
            for (var parameter : node.getPrimaryConstructorParameters()) {
                if (parameter.hasValOrVar()) members.add(new Member(parameter.getName(), "attribute", parameter.getTypeReference()));
                else members.add(new Member(parameter.getName(), "constructor input", parameter.getTypeReference()));
            }
            for (var member : node.getDeclarations()) {
                if (member instanceof KtProperty property) members.add(new Member(property.getName(), "attribute", property.getTypeReference()));
                if (member instanceof KtNamedFunction function) {
                    String parameters = function.getValueParameters().stream().map(parameter ->
                        parameter.getName() + ": " + typeText(parameter.getTypeReference())).reduce((a, b) -> a + ", " + b).orElse("");
                    members.add(new Member(function.getName() + "(" + parameters + ")", "operation", function.getTypeReference()));
                }
            }
            String name = node.getFqName().asString();
            var entity = new Entity("K" + (entities.size() + 1), name, group.isEmpty() ? "app" : group,
                file, node, path, members);
            entities.add(entity);
            byName.computeIfAbsent(name, ignored -> new ArrayList<>()).add(entity);
            addDeclarations(node.getDeclarations(), file, path);
        }
    }

    /** Emits only explicit, unambiguously resolved local type relations, not names guessed from expressions. */
    private void relate(Entity entity) {
        for (var parent : entity.node.getSuperTypeListEntries()) {
            var type = parent.getTypeReference();
            if (type != null && type.getTypeElement() instanceof KtUserType user)
                addEdge(entity, resolve(entity, user), "declares supertype", true);
        }
        for (Member member : entity.members) {
            if (member.type == null || member.kind.equals("operation")) continue;
            KtTypeElement element = member.type.getTypeElement();
            String directMultiplicity = "one declared";
            if (element instanceof KtNullableType nullable) {
                directMultiplicity = "zero or one declared";
                element = nullable.getInnerType();
            }
            if (!(element instanceof KtUserType user)) continue;
            addEdge(entity, resolve(entity, user), member.name + " : " + directMultiplicity, false);
            if (!List.of("List", "MutableList", "Set", "MutableSet", "Collection", "MutableCollection", "Array", "Iterable",
                "Map", "MutableMap").contains(user.getReferencedName())) continue;
            if (user.getTypeArgumentList() == null) continue;
            for (var item : user.getTypeArgumentList().getArguments()) {
                if (item.getTypeReference() != null && item.getTypeReference().getTypeElement() instanceof KtUserType argument)
                    addEdge(entity, resolve(entity, argument), member.name + " : zero to many declared", false);
            }
        }
    }

    /** Uses qualified names, explicit imports, the enclosing type and local package only. */
    private Entity resolve(Entity source, KtUserType reference) {
        String text = nameOf(reference);
        if (text.isEmpty()) return null;
        var candidates = new ArrayList<String>();
        if (text.contains(".")) candidates.add(text);
        for (var imported : source.file.getImportDirectives()) {
            var fq = imported.getImportedFqName();
            if (imported.isAllUnder() || fq == null) continue;
            String name = imported.getAliasName() == null ? fq.shortName().asString() : imported.getAliasName();
            if (text.equals(name) || text.startsWith(name + ".")) candidates.add(fq.asString() + text.substring(name.length()));
        }
        String pkg = source.file.getPackageFqName().asString();
        for (String enclosing = source.qualifiedName; enclosing.startsWith(pkg + ".");
             enclosing = enclosing.substring(0, enclosing.lastIndexOf('.'))) candidates.add(enclosing + "." + text);
        candidates.add(pkg.isEmpty() ? text : pkg + "." + text);
        for (String candidate : candidates) {
            List<Entity> matches = byName.get(candidate);
            if (matches == null) continue;
            var same = matches.stream().filter(target -> target.path.getName(2).equals(source.path.getName(2))).toList();
            if (same.size() == 1) return same.get(0);
            var shared = matches.stream().filter(target -> List.of("commonMain", "sharedJvmMain")
                .contains(target.path.getName(2).toString())).toList();
            if (shared.size() == 1) return shared.get(0);
            return null;
        }
        return null;
    }

    /** Strips nested type arguments without losing the qualifier. */
    private static String nameOf(KtUserType reference) {
        var parent = reference.getQualifier();
        var name = reference.getReferencedName();
        return name == null ? "" : parent == null ? name : nameOf(parent) + "." + name;
    }

    /** Avoids printing inferred references as if verified. */
    private void addEdge(Entity source, Entity target, String label, boolean inherits) {
        if (target != null) {
            var edge = new Edge(source, target, label, inherits);
            if (!edges.contains(edge)) edges.add(edge);
        }
    }

    /** Groups readable diagrams and emits exact type spellings in the accompanying inventory. */
    private String markdown() {
        var out = new StringBuilder("# IVIDS: generated Kotlin architecture inventory\n\n")
            .append("Generated by `:composeApp:generateSourceEerd` from production Kotlin declarations. See [the logical/data EERD](EERD.md) and [physical SQL schema](ARCHITECTURE.md#fysiek-schema-van-librarydb) separately.\n\n")
            .append("Relations are declared syntax, not inferred dependencies or ownership. Cardinalities describe the type only; collection minimums and reverse multiplicities are not verified. Inferred properties, cross-language/externally defined types, and ambiguous references are not drawn. Java, JavaScript and runtime state are outside this Kotlin inventory. Names and types only: no initializer expressions or settings values.\n\n");
        var groups = new LinkedHashMap<String, List<Entity>>();
        for (Entity entity : entities) groups.computeIfAbsent(entity.group, ignored -> new ArrayList<>()).add(entity);
        for (var group : groups.entrySet()) {
            out.append("## ").append(group.getKey()).append("\n\n```mermaid\nclassDiagram\n");
            var visible = new LinkedHashMap<String, Entity>();
            for (Entity entity : group.getValue()) visible.put(entity.id, entity);
            for (Edge edge : edges) if (edge.from.group.equals(group.getKey())) visible.putIfAbsent(edge.to.id, edge.to);
            for (Entity entity : visible.values()) {
                String name = entity.node.getName();
                out.append("    class ").append(entity.id).append("[\"").append(mermaid(name)).append("\"]\n");
                if (!entity.group.equals(group.getKey())) continue;
                for (Member member : entity.members) if (member.kind.equals("attribute")) {
                    out.append("    ").append(entity.id).append(" : ").append(mermaid(member.name))
                        .append(" : ").append(mermaid(typeText(member.type))).append('\n');
                }
            }
            for (Edge edge : edges) if (edge.from.group.equals(group.getKey())) {
                out.append("    ").append(edge.from.id).append(edge.inherits ? " --|> " : " ..> ").append(edge.to.id)
                    .append(" : ").append(mermaid(edge.label)).append('\n');
            }
            out.append("```\n\n");
            for (Entity entity : group.getValue()) {
                out.append("### `").append(entity.qualifiedName).append("`\n\n[")
                    .append(entity.path.getName(2)).append("](").append("../").append(entity.path.toString().replace('\\', '/')).append(")\n\n");
                for (Member member : entity.members) out.append("- ").append(member.kind).append(" `")
                    .append(member.name).append("` · `").append(typeText(member.type)).append("`\n");
                if (!entity.members.isEmpty()) out.append('\n');
            }
        }
        return out.toString();
    }

    /** Collapses line breaks in type syntax without evaluating inferred values. */
    private static String typeText(KtTypeReference type) {
        return type == null ? "not declared" : type.getText().replaceAll("\\s+", " ").trim();
    }

    /** Keeps Mermaid labels parseable; exact Kotlin type spellings appear in the inventory. */
    private static String mermaid(String text) {
        return text.replace('<', '[').replace('>', ']').replace('(', '[').replace(')', ']')
            .replace('"', '\'').replace('\n', ' ');
    }

    /** Returns an invariant slash-separated repository path. */
    private static String relative(Path root, Path path) { return root.relativize(path).toString().replace('\\', '/'); }
}
