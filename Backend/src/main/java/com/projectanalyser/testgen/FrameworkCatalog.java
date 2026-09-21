package com.projectanalyser.testgen;

import java.util.List;
import java.util.regex.Pattern;

/**
 * The frameworks this generator knows how to write tests for.
 *
 * <p>A table rather than a chain of conditionals, so that supporting another
 * framework is one entry and not a new branch in a method that is already long.
 * Order matters: the first match wins, and the list is arranged most-specific
 * first. Next.js before React, React Native before React, NestJS before Express -
 * because every one of those also declares the more general dependency, and
 * matching the general one first would give a Next.js project React conventions
 * and tests that do not know what a server component is.
 *
 * <p>The {@code conventions} text is the part that earns its keep. It goes
 * straight into the generation prompt, and it is the difference between a model
 * writing a generic unit test against a hand-built object and one writing the
 * test a project of that shape would actually accept in review.
 */
final class FrameworkCatalog {

    /**
     * @param manifest which file declares this, e.g. package.json
     * @param marker   what to find in it. A dependency name, usually quoted, so
     *                 that "react" does not match "react-native" or "preact"
     */
    record Rule(
            String manifest,
            Pattern marker,
            String language,
            String framework,
            String fileExtension,
            String defaultTestFramework,
            String conventions
    ) {}

    private FrameworkCatalog() {
    }

    private static Pattern dependency(String name) {
        // Quoted, to match a JSON dependency key rather than any mention of the
        // word anywhere in the file.
        return Pattern.compile("\"" + Pattern.quote(name) + "\"\\s*:");
    }

    private static Pattern contains(String text) {
        return Pattern.compile(Pattern.quote(text), Pattern.CASE_INSENSITIVE);
    }

    static final List<Rule> RULES = List.of(

            /* ---------------------------------------------------------- JVM */

            new Rule("pom.xml", contains("spring-boot"), "java", "Spring Boot", "java", "junit5", """
                    Use JUnit 5 with AssertJ assertions.

                    Pick the narrowest slice that exercises the target:
                    - a @RestController or @Controller: @WebMvcTest(TheController.class) with \
                    MockMvc, and @MockitoBean for every collaborator it injects. Assert on status, \
                    the response body via jsonPath, and the arguments captured from the mocks.
                    - a @Repository or Spring Data interface: @DataJpaTest with the provided \
                    TestEntityManager to arrange rows. Do not mock the repository under test.
                    - a @Service or plain class: no Spring context at all. Construct it directly \
                    with Mockito mocks - a test that boots a context to check an if statement is \
                    slow for no reason.

                    Never use @SpringBootTest unless the target genuinely needs the whole context; \
                    it is seconds per test class.
                    Do not test getters, setters, or framework annotations."""),

            new Rule("build.gradle", contains("org.springframework.boot"), "java", "Spring Boot", "java", "junit5", """
                    Use JUnit 5 with AssertJ assertions.

                    Pick the narrowest slice that exercises the target: @WebMvcTest with MockMvc \
                    for controllers, @DataJpaTest for repositories, and plain JUnit with Mockito \
                    for services and ordinary classes. Avoid @SpringBootTest unless the target \
                    genuinely needs the full context."""),

            new Rule("build.gradle.kts", contains("org.springframework.boot"), "kotlin", "Spring Boot", "kt", "junit5", """
                    Use JUnit 5 with AssertJ, written in Kotlin. Prefer @WebMvcTest with MockMvc \
                    for controllers and plain unit tests with MockK or Mockito for services. \
                    Use backtick-quoted descriptive test names, which is the Kotlin convention."""),

            new Rule("pom.xml", contains("<artifactId>quarkus"), "java", "Quarkus", "java", "junit5", """
                    Use JUnit 5 with @QuarkusTest, and RestAssured for HTTP endpoints \
                    (given().when().get(...).then().statusCode(200)). Use @InjectMock for \
                    collaborators."""),

            new Rule("pom.xml", Pattern.compile("<artifactId>[^<]*</artifactId>"), "java", "Java", "java", "junit5", """
                    Use JUnit 5 with AssertJ assertions and Mockito for collaborators. \
                    Construct the class under test directly. Do not test getters or setters."""),

            /* ------------------------------------------------- JS ecosystem */

            new Rule("package.json", dependency("react-native"), "typescript", "React Native", "tsx", "jest", """
                    Use Jest with @testing-library/react-native.

                    render() the component, query with getByText / getByRole / getByTestId, and \
                    drive interaction with fireEvent.press. Never assert on internal state or on \
                    component instances - test what a user of the screen can observe.
                    Mock native modules the component imports with jest.mock(...)."""),

            new Rule("package.json", dependency("next"), "typescript", "Next.js", "tsx", "jest", """
                    Use React Testing Library with the project's runner.

                    Server components cannot be rendered by RTL: for those, test the exported \
                    data functions directly and leave the component alone. For client components \
                    ('use client'), render() and query by accessible role or text. \
                    Mock next/navigation hooks (useRouter, useSearchParams) when the component \
                    uses them, or render throws."""),

            new Rule("package.json", dependency("@angular/core"), "typescript", "Angular", "ts", "jasmine", """
                    Use Jasmine with the Angular TestBed.

                    TestBed.configureTestingModule({ declarations / imports: [...], providers: \
                    [{ provide: SomeService, useValue: spyObject }] }), then createComponent and \
                    fixture.detectChanges(). Use jasmine.createSpyObj for collaborators. \
                    For services with HTTP, use HttpClientTestingModule and HttpTestingController \
                    and assert the request was made, then flush a response."""),

            new Rule("package.json", dependency("@nestjs/core"), "typescript", "NestJS", "ts", "jest", """
                    Use Jest with Test.createTestingModule from @nestjs/testing.

                    Override every provider the target injects with a mock via \
                    .overrideProvider(X).useValue({...}). For controllers, resolve the controller \
                    from the module and call its methods directly rather than going over HTTP \
                    unless the routing itself is the thing under test."""),

            new Rule("package.json", dependency("vue"), "typescript", "Vue", "ts", "vitest", """
                    Use Vitest with @vue/test-utils.

                    mount() the component (not shallowMount unless the children are genuinely \
                    irrelevant), pass props through the props option, and assert on \
                    wrapper.text() or wrapper.find(...). Trigger events with \
                    await wrapper.find('button').trigger('click') - the await matters, or the \
                    DOM has not updated when you assert. Stub child components that fetch."""),

            new Rule("package.json", dependency("svelte"), "typescript", "Svelte", "ts", "vitest", """
                    Use Vitest with @testing-library/svelte. render() the component with props, \
                    query by role or text, and await user interactions."""),

            new Rule("package.json", dependency("react"), "typescript", "React", "tsx", "vitest", """
                    Use React Testing Library with the project's runner.

                    render() the component and query by accessible role or visible text \
                    (getByRole, getByLabelText, getByText). Drive interaction with userEvent, \
                    not fireEvent, and await it. Never assert on state, props, or implementation \
                    details - if a refactor that keeps the behaviour breaks the test, the test is \
                    wrong.
                    For components that fetch, mock the module they import rather than global \
                    fetch where possible. Use findBy* for anything asynchronous."""),

            new Rule("package.json", dependency("express"), "typescript", "Express", "ts", "jest", """
                    Use the project's runner with supertest.

                    request(app).get('/path').expect(200), asserting on the body. Mock the data \
                    layer the route handler calls. Export the app separately from the listen() \
                    call if the project does; if it does not, test the handler function directly."""),

            /* ---------------------------------------------------- .NET / Go */

            new Rule("*.csproj", contains("Microsoft.NET.Sdk.Web"), "csharp", "ASP.NET Core", "cs", "xunit", """
                    Use xUnit with FluentAssertions if the project has it, otherwise Assert.

                    [Fact] for single cases and [Theory] with [InlineData] for table-driven ones. \
                    For controllers, construct the controller directly with Moq mocks \
                    (new Mock<IService>()) and assert on the returned IActionResult type and its \
                    Value. Use WebApplicationFactory<Program> only when the pipeline itself - \
                    routing, filters, model binding - is what is being tested."""),

            new Rule("*.csproj", Pattern.compile("<Project\\s+Sdk="), "csharp", ".NET", "cs", "xunit", """
                    Use xUnit: [Fact] for single cases, [Theory] with [InlineData] for \
                    table-driven ones, and Moq for collaborators. Name tests \
                    MethodUnderTest_Scenario_ExpectedResult."""),

            new Rule("go.mod", Pattern.compile("^module\\s", Pattern.MULTILINE), "go", "Go", "go", "testing", """
                    Use the standard testing package with table-driven tests: a slice of anonymous \
                    structs with a name field, iterated with t.Run(tt.name, func(t *testing.T){...}). \
                    Use httptest.NewRecorder and httptest.NewRequest for handlers. \
                    Do not add a third-party assertion library the project does not already use."""),

            /* ------------------------------------------------------- Python */

            new Rule("requirements.txt", contains("django"), "python", "Django", "py", "pytest", """
                    Use pytest with pytest-django if it is installed, otherwise django.test.TestCase.

                    Mark database tests with @pytest.mark.django_db. Use the django_test client \
                    fixture for views and assert on response.status_code and response.context. \
                    Build model instances with the ORM in the test rather than loading fixtures. \
                    For forms, instantiate with a data dict and assert on is_valid() and errors."""),

            new Rule("requirements.txt", contains("fastapi"), "python", "FastAPI", "py", "pytest", """
                    Use pytest with fastapi.testclient.TestClient.

                    client = TestClient(app), then client.get('/path') and assert on \
                    response.status_code and response.json(). Override dependencies with \
                    app.dependency_overrides[get_db] = lambda: fake rather than patching, which \
                    is what the framework provides the hook for. Use pytest.mark.parametrize for \
                    validation cases."""),

            new Rule("requirements.txt", contains("flask"), "python", "Flask", "py", "pytest", """
                    Use pytest with the Flask test client.

                    Build the client from an app fixture: app.config['TESTING'] = True, then \
                    app.test_client(). Assert on response.status_code and response.get_json(). \
                    Use monkeypatch or unittest.mock.patch for the data layer."""),

            new Rule("pyproject.toml", contains("django"), "python", "Django", "py", "pytest", """
                    Use pytest with pytest-django. Mark database tests with \
                    @pytest.mark.django_db and use the client fixture for views."""),

            new Rule("pyproject.toml", contains("fastapi"), "python", "FastAPI", "py", "pytest", """
                    Use pytest with fastapi.testclient.TestClient, overriding dependencies through \
                    app.dependency_overrides rather than patching."""),

            new Rule("pyproject.toml", Pattern.compile("\\[(tool\\.poetry|project)\\]"), "python", "Python", "py", "pytest", """
                    Use pytest. Plain functions named test_*, parametrize with \
                    @pytest.mark.parametrize, and fixtures for shared setup. \
                    Use monkeypatch or unittest.mock for collaborators."""),

            new Rule("requirements.txt", Pattern.compile("\\S"), "python", "Python", "py", "pytest", """
                    Use pytest. Plain functions named test_*, parametrize with \
                    @pytest.mark.parametrize, and fixtures for shared setup."""),

            /* ---------------------------------------------------------- PHP */

            new Rule("composer.json", dependency("laravel/framework"), "php", "Laravel", "php", "phpunit", """
                    Use PHPUnit through Laravel's TestCase (Tests\\TestCase), or Pest if the \
                    project uses it.

                    Use the RefreshDatabase trait for anything touching the database, and model \
                    factories (User::factory()->create()) rather than raw inserts. \
                    For HTTP, $this->getJson('/api/path')->assertStatus(200)->assertJson([...]). \
                    Use Mockery or $this->mock(Service::class) for collaborators."""),

            new Rule("composer.json", dependency("symfony/framework-bundle"), "php", "Symfony", "php", "phpunit", """
                    Use PHPUnit with KernelTestCase for services and WebTestCase for controllers. \
                    Get services from the test container; do not construct them by hand when they \
                    have wiring."""),

            new Rule("composer.json", Pattern.compile("\"require\""), "php", "PHP", "php", "phpunit", """
                    Use PHPUnit. Extend PHPUnit\\Framework\\TestCase, name methods test*, and use \
                    createMock() for collaborators."""),

            /* --------------------------------------------------------- Ruby */

            new Rule("Gemfile", contains("rails"), "ruby", "Rails", "rb", "rspec", """
                    Use RSpec if the project has rspec-rails, otherwise Minitest. \
                    Request specs for controllers (get '/path'; expect(response).to have_http_status(:ok)), \
                    and plain specs for models. Use FactoryBot if present, fixtures otherwise.""")
    );

    /**
     * Test runners, detected separately from the framework.
     *
     * A React project may be on vitest or jest, a Python one on pytest or plain
     * unittest, a .NET one on xUnit, NUnit or MSTest. Assuming from the
     * application framework produces a file that will not run, so the manifest
     * is asked directly and the catalogue default is only a fallback.
     */
    static final List<Rule> TEST_RUNNERS = List.of(
            new Rule("package.json", dependency("vitest"), null, null, null, "vitest", ""),
            new Rule("package.json", dependency("jest"), null, null, null, "jest", ""),
            new Rule("package.json", dependency("@jest/globals"), null, null, null, "jest", ""),
            new Rule("package.json", dependency("jasmine-core"), null, null, null, "jasmine", ""),
            new Rule("package.json", dependency("mocha"), null, null, null, "mocha", ""),
            new Rule("requirements.txt", contains("pytest"), null, null, null, "pytest", ""),
            new Rule("pyproject.toml", contains("pytest"), null, null, null, "pytest", ""),
            new Rule("composer.json", dependency("pestphp/pest"), null, null, null, "pest", ""),
            new Rule("composer.json", dependency("phpunit/phpunit"), null, null, null, "phpunit", ""),
            new Rule("*.csproj", contains("xunit"), null, null, null, "xunit", ""),
            new Rule("*.csproj", contains("NUnit"), null, null, null, "nunit", ""),
            new Rule("*.csproj", contains("MSTest"), null, null, null, "mstest", ""),
            new Rule("pom.xml", contains("junit-jupiter"), null, null, null, "junit5", ""),
            new Rule("pom.xml", contains("<artifactId>junit</artifactId>"), null, null, null, "junit4", ""),
            new Rule("Gemfile", contains("rspec"), null, null, null, "rspec", ""));
}
