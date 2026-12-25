/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.navigation

import io.askimo.core.language.CodeLanguage
import org.junit.jupiter.api.Test
import kotlin.test.assertTrue

/** Lines mark the symbol to classify with `«»`. */
class DeclarationPatternsTest {
    private fun check(language: CodeLanguage, declarations: List<String>, usages: List<String>) {
        val wrong = declarations.filterNot { isDeclaration(language, it) }.map { "not a declaration: $it" } +
            usages.filter { isDeclaration(language, it) }.map { "not a usage: $it" }
        assertTrue(wrong.isEmpty(), wrong.joinToString("\n"))
    }

    private fun isDeclaration(language: CodeLanguage, marked: String): Boolean {
        val start = marked.indexOf('«')
        val end = marked.indexOf('»')
        return DeclarationPatterns.isDeclaration(
            language,
            marked.substring(start + 1, end),
            marked.substring(0, start).trimStart(),
            marked.substring(end + 1),
        )
    }

    @Test
    fun kotlin() = check(
        CodeLanguage.KOTLIN,
        declarations = listOf(
            "class «Greeter» : Base()",
            "data class «Point»(val x: Int)",
            "object «Registry» {",
            "typealias «Id» = String",
            "fun «greet»(name: String) {",
            "override suspend fun «load»(): Data",
            "fun <T> List<T>.«second»(): T = this[1]",
            "val «total» = 0",
            "private lateinit var «view»: View",
            "val String.«initial»: Char get() = this[0]",
            "fun greet(«name»: String, times: Int)",
            "fun greet(name: String, «times»: Int)",
            "class Point(private val «x»: Int, val y: Int)",
            "    «name»: String,",
            "val («first», second) = pair",
            "val (first, «second») = pair",
            "items.map { «item» -> item.id }",
            "items.forEachIndexed { index, «item» -> println(item) }",
            "for («item» in items) {",
            "catch («e»: IOException) {",
            "    «RED»,",
            "    «GREEN»(0x00ff00),",
        ),
        usages = listOf(
            "return «greet»(name)",
            "val x = «total» + 1",
            "«greet»(\"x\")",
            "user.«greet»()",
            "items.map { item -> «item».id }",
            "for (item in «items») {",
            "greet(«name» = \"x\")",
            "if («total» == 0) return",
            "Foo::«bar»",
            "val x: «Greeter» = Greeter()",
        ),
    )

    @Test
    fun java() = check(
        CodeLanguage.JAVA,
        declarations = listOf(
            "public class «Service» implements Runnable {",
            "public @interface «Marker» {",
            "record «Point»(int x, int y) {}",
            "public void «run»() {",
            "@Override public String «toString»() {",
            "private final Map<String, List<Integer>> «cache» = new HashMap<>();",
            "void handle(int a, String «name») {",
            "for (int «i» = 0; i < n; i++) {",
            "String[] «parts» = line.split(\",\");",
            "list.forEach(«x» -> x.run());",
            "map.forEach((k, «v») -> use(v));",
            "    «ACTIVE»,",
        ),
        usages = listOf(
            "return «cache»;",
            "«run»();",
            "this.«run»();",
            "Service s = new «Service»();",
            "public «Service»() {",
            "x = «total» * 2;",
            "if (ready) «total» = 1;",
            "throw «error»;",
            "case «ACTIVE»:",
        ),
    )

    @Test
    fun cFamily() = check(
        CodeLanguage.CPP,
        declarations = listOf(
            "struct «Point» {",
            "class «Widget» : public Base {",
            "enum class «Color» {",
            "namespace «io» {",
            "#define «MAX_SIZE» 10",
            "int «count» = 0;",
            "static const char *«name»;",
            "void Widget::«draw»() const {",
            "std::vector<int> «items»;",
            "const auto& «ref» = items[0];",
            "typedef unsigned long «size_type»;",
            "} «Point»;",
            "using «Ptr» = std::unique_ptr<Widget>;",
            "int add(int a, int «b») {",
        ),
        usages = listOf(
            "«draw»();",
            "return «count»;",
            "p = «count» + 1;",
            "struct «Point» *p = NULL;",
            "class «Widget»;",
            "delete «ptr»;",
            "Widget::«Widget»() {",
            "auto w = new «Widget»();",
        ),
    )

    @Test
    fun csharp() = check(
        CodeLanguage.CSHARP,
        declarations = listOf(
            "public sealed class «Service» : IService",
            "public record «Person»(string Name);",
            "public int «Count» { get; set; }",
            "public async Task<int> «RunAsync»(CancellationToken token)",
            "var «total» = 0;",
            "TryParse(text, out var «result»);",
            "items.Select(«x» => x.Id)",
        ),
        usages = listOf(
            "TryParse(text, out «result»);",
            "return «total»;",
            "foreach (var x in «items»)",
            "«RunAsync»(token);",
        ),
    )

    @Test
    fun go() = check(
        CodeLanguage.GO,
        declarations = listOf(
            "func «Handle»(w http.ResponseWriter) {",
            "func (s *Server) «Start»() error {",
            "func (s *Server) Start(ctx context.Context, «port» int) error {",
            "func («s» *Server) Start() error {",
            "type «Config» struct {",
            "var «ErrClosed» = errors.New(\"closed\")",
            "«count» := 0",
            "a, «b» := split(x)",
            "if «err» := run(); err != nil {",
            "for «i», v := range xs {",
            "    «Name» string",
            "    «Timeout» time.Duration `json:\"timeout\"`",
            "    «Red» = iota",
        ),
        usages = listOf(
            "return «count»",
            "«count» = 1",
            "fmt.Println(«count»)",
            "s.«Start»()",
            "if «err» != nil {",
        ),
    )

    @Test
    fun python() = check(
        CodeLanguage.PYTHON,
        declarations = listOf(
            "def «run»(self):",
            "async def «fetch»(url):",
            "class «Model»(Base):",
            "«total» = 0",
            "a, «b» = pair",
            "self.«name» = name",
            "«name»: str",
            "«name»: str = \"x\"",
            "def f(self, «value»=None):",
            "def f(*«args», **kwargs):",
            "for «item» in items:",
            "with open(path) as «fh»:",
            "except ValueError as «error»:",
        ),
        usages = listOf(
            "return «total»",
            "if «total» == 0:",
            "print(«total»)",
            "«total» += 1",
            "self.«run»()",
        ),
    )

    @Test
    fun javascript() = check(
        CodeLanguage.TYPESCRIPT,
        declarations = listOf(
            "function «render»(props) {",
            "export default async function «load»() {",
            "export class «App» extends Component {",
            "interface «Props» {",
            "type «Id» = string;",
            "enum «Color» {",
            "const «count» = 0;",
            "const { a, «b» } = obj;",
            "let [«first»] = items;",
            "  «render»() {",
            "  async «load»(id: string): Promise<void> {",
            "  «save»(item: Item): void;",
            "  «name»: string;",
            "  «name»?: string;",
            "  private «cache» = new Map();",
            "const user = { «name»: 'x' };",
            "function add(a, «b») {",
            "items.map(«x» => x.id)",
            "const add = (a, «b») => a + b;",
            "const add = (a: number, «b»: number): number => a + b;",
            "} catch («error») {",
        ),
        usages = listOf(
            "return «count»;",
            "«render»();",
            "this.«render»();",
            "if («count» > 0) {",
            "x = «count»;",
            "describe('x', () => «render»());",
        ),
    )

    @Test
    fun rust() = check(
        CodeLanguage.RUST,
        declarations = listOf(
            "fn «main»() {",
            "pub async fn «serve»(addr: SocketAddr) -> Result<()> {",
            "pub struct «Config» {",
            "impl Trait for X { type «Output» = u8; }",
            "macro_rules! «hashmap» {",
            "const «MAX»: usize = 10;",
            "static mut «COUNTER»: u32 = 0;",
            "let mut «count» = 0;",
            "let (a, «b») = pair;",
            "if let Some(«value») = opt {",
            "    pub «name»: String,",
            "fn add(a: i32, «b»: i32) -> i32 {",
            "xs.iter().map(|«x»| x + 1)",
            "for «item» in items {",
            "    «Red»,",
            "    «Rgb»(u8, u8, u8),",
        ),
        usages = listOf(
            "«count» += 1;",
            "println!(\"{}\", «count»);",
            "Config::«new»()",
            "let x = «count»;",
        ),
    )

    @Test
    fun ruby() = check(
        CodeLanguage.RUBY,
        declarations = listOf(
            "def «call»(env)",
            "def self.«build»(attrs)",
            "def «valid?»",
            "class «User» < ApplicationRecord",
            "module «Admin»",
            "attr_reader :id, :«name»",
            "«total» = 0",
            "«@cache» ||= {}",
            "def call(env, «options» = {})",
            "items.each do |«item»|",
            "items.each_with_index { |item, «index»| puts index }",
        ),
        usages = listOf(
            "«total» += 1",
            "puts «total»",
            "if «total» == 0",
            "user.«call»(env)",
        ),
    )

    @Test
    fun php() = check(
        CodeLanguage.PHP,
        declarations = listOf(
            "function «render»(\$a)",
            "public static function «create»(): self",
            "class «User» extends Model",
            "private ?string «\$name»;",
            "public function f(int «\$a», \$b)",
            "«\$total» = 0;",
            "foreach (\$items as «\$item») {",
            "foreach (\$items as \$key => «\$item») {",
            "const «MAX» = 10;",
            "define('«APP_ENV»', 'prod');",
        ),
        usages = listOf(
            "return «\$total»;",
            "echo «\$total»;",
            "\$this->«render»();",
            "«render»(\$x);",
        ),
    )

    @Test
    fun swift() = check(
        CodeLanguage.SWIFT,
        declarations = listOf(
            "func «load»() {",
            "struct «Item»: Codable {",
            "protocol «Store» {",
            "let «x» = 1",
            "private var «count»: Int = 0",
            "func f(_ «value»: Int)",
            "func f(with «value»: Int)",
            "items.map { «x» in x * 2 }",
            "    case «loading»",
            "for «item» in items {",
        ),
        usages = listOf(
            "return «x»",
            "print(«count»)",
            "case .«loading»:",
        ),
    )

    @Test
    fun shell() = check(
        CodeLanguage.SHELL,
        declarations = listOf(
            "«NAME»=value",
            "export «PATH»=/usr/bin",
            "local «result»=\$(run)",
            "function «deploy» {",
            "«deploy»() {",
            "for «file» in *.txt; do",
            "read -r «line»",
        ),
        usages = listOf(
            "echo \$«NAME»",
            "«deploy» --force",
        ),
    )

    @Test
    fun sql() = check(
        CodeLanguage.SQL,
        declarations = listOf(
            "CREATE TABLE «users» (",
            "create or replace view «active_users» as",
            "CREATE TABLE IF NOT EXISTS public.«orders» (",
            "WITH «recent» AS (",
            "), «totals» AS (",
        ),
        usages = listOf(
            "SELECT * FROM «users»",
            "JOIN «orders» o ON o.user_id = u.id",
        ),
    )
}
