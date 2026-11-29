package de.openvalue.kimai.mcp.acceptance;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.lang.reflect.Method;
import java.lang.reflect.Type;
import java.net.HttpURLConnection;
import java.net.http.HttpRequest;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Acceptance tests for spec 002: the write boundary, checked with ArchUnit on the production classes. */
class Spec002WriteBoundaryArchTest {

    private static final String WRITE_CLIENT = "KimaiWriteClient";
    private static final String CREATE_TOOL = "CreateTimesheetEntryTool";

    private static JavaClasses productionClasses;

    @BeforeAll
    static void importProductionClasses() {
        productionClasses = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("de.openvalue.kimai.mcp");
    }

    /** The class itself or one of its nested classes. */
    private static DescribedPredicate<JavaClass> isOrIsNestedIn(String simpleName) {
        return DescribedPredicate.describe("is or is nested in " + simpleName, c -> {
            String top = c.getName().substring(c.getPackageName().length() + 1);
            int dollar = top.indexOf('$');
            return (dollar < 0 ? top : top.substring(0, dollar)).equals(simpleName);
        });
    }

    private static JavaClass singleClassNamed(String simpleName) {
        List<JavaClass> matches = productionClasses.stream()
                .filter(c -> c.getSimpleName().equals(simpleName))
                .toList();
        assertEquals(1, matches.size(), "Expected exactly one production class named " + simpleName);
        return matches.get(0);
    }

    @Test
    @DisplayName("AC-41: Only the write client sends non-GET requests")
    void ac41_onlyTheWriteClientSendsNonGetRequests() {
        // The rule is only meaningful if the write client exists.
        singleClassNamed(WRITE_CLIENT);

        noClasses().that(DescribedPredicate.not(isOrIsNestedIn(WRITE_CLIENT)))
                .should().callMethod(HttpRequest.Builder.class, "POST", HttpRequest.BodyPublisher.class)
                .orShould().callMethod(HttpRequest.Builder.class, "PUT", HttpRequest.BodyPublisher.class)
                .orShould().callMethod(HttpRequest.Builder.class, "DELETE")
                .orShould().callMethod(HttpRequest.Builder.class, "method", String.class,
                        HttpRequest.BodyPublisher.class)
                .check(productionClasses);

        noClasses().should().dependOnClassesThat().areAssignableTo(HttpURLConnection.class)
                .check(productionClasses);
    }

    @Test
    @DisplayName("AC-42: Write client is only used by the create tool")
    void ac42_writeClientIsOnlyUsedByTheCreateTool() {
        singleClassNamed(WRITE_CLIENT);
        singleClassNamed(CREATE_TOOL);

        noClasses().that(DescribedPredicate.not(isOrIsNestedIn(CREATE_TOOL))
                        .and(DescribedPredicate.not(isOrIsNestedIn(WRITE_CLIENT))))
                .should().dependOnClassesThat().haveSimpleName(WRITE_CLIENT)
                .check(productionClasses);

        noClasses().that().haveSimpleName("CurrentMonthGapsTool")
                .should().dependOnClassesThat().haveSimpleName(WRITE_CLIENT)
                .check(productionClasses);
    }

    @Test
    @DisplayName("AC-43: Write client has a narrow interface")
    void ac43_writeClientHasANarrowInterface() {
        JavaClass writeClient = singleClassNamed(WRITE_CLIENT);

        List<JavaMethod> publicMethods = writeClient.getAllMethods().stream()
                .filter(m -> m.getModifiers().contains(JavaModifier.PUBLIC))
                .filter(m -> !m.getOwner().isEquivalentTo(Object.class))
                .toList();
        assertEquals(1, publicMethods.size(),
                "Expected exactly one public method besides Object's, but got: " + publicMethods);
        JavaMethod method = publicMethods.get(0);
        assertEquals("createTimesheet", method.getName());

        Type[] parameterTypes = ((Method) method.reflect()).getGenericParameterTypes();
        assertEquals(
                List.of("java.time.LocalDateTime", "java.time.LocalDateTime", "long", "long",
                        "java.util.Optional<java.lang.String>"),
                Arrays.stream(parameterTypes).map(Type::getTypeName).toList());
    }
}
