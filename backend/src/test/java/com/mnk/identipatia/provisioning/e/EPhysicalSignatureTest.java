package com.mnk.identipatia.provisioning.e;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.sql.Statement;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Pure inventory check: the reviewed E01 snapshot is complete before any database run. */
class EPhysicalSignatureTest {
    @Test void reviewedV18ColumnSnapshotCoversEveryTableWithoutDuplicates() throws Exception {
        try (var resource = getClass().getClassLoader()
                .getResourceAsStream("provisioning/e/v18-columns.tsv")) {
            assertThat(resource).isNotNull();
            var rows = Arrays.stream(new String(resource.readAllBytes(), StandardCharsets.UTF_8)
                    .split("\\R")).filter(line -> !line.isBlank()).toList();
            assertThat(rows).hasSize(290).doesNotHaveDuplicates();
            assertThat(rows).allSatisfy(line -> assertThat(line.split("\\t", -1)).hasSize(5));
            Set<String> tables = rows.stream().map(line -> line.split("\\t", 2)[0])
                    .collect(Collectors.toSet());
            assertThat(tables).containsExactlyInAnyOrderElementsOf(
                    com.mnk.identipatia.provisioning.SchemaContract.TABLES);
        }
    }

    @Test void reviewedConstraintAndIndexInventoriesAreDistinctAndComplete() throws Exception {
        for (String[] inventory : new String[][]{
                {"v18-constraints.txt", "147"}, {"v18-indexes.txt", "22"}}) {
            try (var resource = getClass().getClassLoader()
                    .getResourceAsStream("provisioning/e/" + inventory[0])) {
                assertThat(resource).isNotNull();
                var names = Arrays.stream(new String(resource.readAllBytes(), StandardCharsets.UTF_8)
                        .split("\\R")).filter(line -> !line.isBlank()).toList();
                assertThat(names).hasSize(Integer.parseInt(inventory[1])).doesNotHaveDuplicates();
                assertThat(names).allSatisfy(name -> assertThat(name).matches("[A-Z0-9_]+"));
            }
        }
    }

    @Test void approvedDefinitionsCoverKeysActionsExpressionsAndOrderedIndexColumns() throws Exception {
        Map<String, Set<String>> columns = new HashMap<>();
        for (String line : lines("v18-columns.tsv")) {
            String[] fields = line.split("\\t", -1);
            columns.computeIfAbsent(fields[0], ignored -> new HashSet<>()).add(fields[1]);
        }
        List<String> constraintNames = lines("v18-constraints.txt");
        List<String> indexNames = lines("v18-indexes.txt");
        List<String> constraints = lines("v18-constraint-definitions.tsv");
        List<String> indexes = lines("v18-index-definitions.tsv");
        assertThat(constraints).hasSize(147);
        assertThat(indexes).hasSize(22);
        Map<String, Integer> types = new HashMap<>();
        Set<String> names = new HashSet<>();
        for (String line : constraints) {
            String[] f = line.split("\\t", -1);
            assertThat(f).hasSize(10);
            assertThat(columns).containsKey(f[0]);
            assertThat(names.add(f[1])).isTrue();
            types.merge(f[2], 1, Integer::sum);
            for (String key : f[3].split(","))
                if (!key.isEmpty()) assertThat(columns.get(f[0])).contains(key);
            if ("f".equals(f[2])) {
                assertThat(columns).containsKey(f[4]);
                String[] local = f[3].split(",");
                String[] remote = f[5].split(",");
                assertThat(remote).hasSameSizeAs(local);
                for (String key : remote) assertThat(columns.get(f[4])).contains(key);
                assertThat(f[6]).isIn("NO ACTION", "CASCADE", "RESTRICT", "SET NULL", "SET DEFAULT");
                assertThat(f[7]).isIn("NO ACTION", "CASCADE", "RESTRICT", "SET NULL", "SET DEFAULT");
                assertThat(f[8]).isIn("SIMPLE", "FULL", "PARTIAL");
            } else if ("c".equals(f[2])) {
                assertThat(f[3]).as(f[1] + " unspecified CHECK key").isEmpty();
                assertThat(f[9]).isNotBlank();
                var matcher = java.util.regex.Pattern.compile("\\\"([A-Z0-9_]+)\\\"").matcher(f[9]);
                while (matcher.find()) assertThat(columns.get(f[0])).contains(matcher.group(1));
            }
        }
        assertThat(types).containsEntry("p", 19).containsEntry("f", 31)
                .containsEntry("u", 14).containsEntry("c", 83);
        assertThat(names).containsExactlyInAnyOrderElementsOf(constraintNames);
        names.clear();
        for (String line : indexes) {
            String[] f = line.split("\\t", -1);
            assertThat(f).hasSize(5);
            assertThat(columns).containsKey(f[0]);
            assertThat(names.add(f[1])).isTrue();
            assertThat(f[2]).isIn("TRUE", "FALSE");
            assertThat(f[3]).isNotBlank();
            for (String part : new String[]{f[3], f[4]}) {
                var matcher = java.util.regex.Pattern.compile("\\\"([A-Z0-9_]+)\\\"").matcher(part);
                while (matcher.find()) assertThat(columns.get(f[0])).contains(matcher.group(1));
            }
        }
        assertThat(names).containsExactlyInAnyOrderElementsOf(indexNames);
    }

    @Test void matchesOnlySpecifiedLocalKeysAndPreservesOrder() {
        assertThatCode(() -> EProvisioningContractIT.assertConstraintLocalKey(
                "CK_EXAMPLE", "c", "", "HASH_COLUMN")).doesNotThrowAnyException();
        assertThatThrownBy(() -> EProvisioningContractIT.assertConstraintLocalKey(
                "CK_EXAMPLE", "c", "HASH_COLUMN", "OTHER_COLUMN"))
                .hasMessageContaining("constraint=CK_EXAMPLE attribute=local-key expected=HASH_COLUMN observed=OTHER_COLUMN");
        for (String type : List.of("p", "f", "u")) {
            assertThatCode(() -> EProvisioningContractIT.assertConstraintLocalKey(
                    "KEY_EXAMPLE", type, "FIRST_COLUMN,SECOND_COLUMN", "FIRST_COLUMN,SECOND_COLUMN"))
                    .doesNotThrowAnyException();
            assertThatThrownBy(() -> EProvisioningContractIT.assertConstraintLocalKey(
                    "KEY_EXAMPLE", type, "FIRST_COLUMN,SECOND_COLUMN", "SECOND_COLUMN,FIRST_COLUMN"))
                    .hasMessageContaining("expected=FIRST_COLUMN,SECOND_COLUMN observed=SECOND_COLUMN,FIRST_COLUMN");
            assertThatThrownBy(() -> EProvisioningContractIT.assertConstraintLocalKey(
                    "KEY_EXAMPLE", type, "FIRST_COLUMN", ""))
                    .hasMessageContaining("expected=FIRST_COLUMN observed=<empty>");
        }
    }

    @Test void rejectsDifferentCheckDefinitionsWithoutPublishingExpressionText() {
        String expected = "CHECK (PROTECTED_COLUMN = 'expected-literal')";
        String observed = "CHECK (PROTECTED_COLUMN = 'observed-literal')";
        assertThatCode(() -> EProvisioningContractIT.assertConstraintAttribute(
                "CK_EXAMPLE", "check-canonical-definition", expected, expected)).doesNotThrowAnyException();
        assertThatThrownBy(() -> EProvisioningContractIT.assertConstraintAttribute(
                "CK_EXAMPLE", "check-canonical-definition", expected, observed))
                .hasMessageMatching("E_CONSTRAINT_MISMATCH: constraint=CK_EXAMPLE attribute=check-canonical-definition"
                        + " expected=sha256:[0-9a-f]{64} observed=sha256:[0-9a-f]{64}");
    }

    @Test void runtimeDmlAndRoleProbesRequirePermissionDenialAndAlwaysRollBack() throws SQLException {
        var update = EProvisioningContractIT.AclProbe.RESULT_UPDATE;
        var role = EProvisioningContractIT.AclProbe.MIGRATOR_ROLE;
        Connection connection = mock(Connection.class);
        Statement statement = mock(Statement.class);
        when(connection.createStatement()).thenReturn(statement);
        when(statement.execute(update.sql))
                .thenThrow(new SQLException("synthetic denial", "42501"))
                .thenThrow(new SQLException("synthetic missing table", "42P01"));

        EProvisioningContractIT.verifyAclProbe(connection, update);
        assertThatThrownBy(() -> EProvisioningContractIT.verifyAclProbe(connection, update))
                .isInstanceOf(AssertionError.class);
        assertThatThrownBy(() -> EProvisioningContractIT.verifyAclProbe(connection, role))
                .isInstanceOf(AssertionError.class);

        verify(connection, times(3)).rollback();
        verify(connection, never()).commit();
    }

    @Test void runtimeGrantWarningPassesOnlyWithUnchangedAclAndVerifiedRollback() throws SQLException {
        var grant = EProvisioningContractIT.AclProbe.PUBLIC_GRANT;
        Connection connection = mock(Connection.class);
        Statement statement = mock(Statement.class);
        when(connection.createStatement()).thenReturn(statement);
        when(statement.getWarnings()).thenReturn(new SQLWarning("synthetic warning", "01007"));
        var before = grantAcl(false);
        var during = grantAcl(false);
        var after = grantAcl(false);
        var beforeUnexpectedGrant = grantAcl(false);
        var duringUnexpectedGrant = grantAcl(true);
        var afterUnexpectedGrant = grantAcl(false);
        when(statement.executeQuery(anyString()))
                .thenReturn(before, during, after, beforeUnexpectedGrant, duringUnexpectedGrant, afterUnexpectedGrant);

        EProvisioningContractIT.verifyAclProbe(connection, grant);
        assertThatThrownBy(() -> EProvisioningContractIT.verifyAclProbe(connection, grant))
                .hasMessageContaining("PUBLIC_GRANT ACL before-rollback");

        verify(connection, times(2)).rollback();
        verify(statement, times(6)).executeQuery(anyString());
        verify(connection, never()).commit();
    }

    private static ResultSet grantAcl(boolean publicSelect) throws SQLException {
        ResultSet result = mock(ResultSet.class);
        when(result.next()).thenReturn(true);
        when(result.getBoolean(1)).thenReturn(true);
        when(result.getBoolean(3)).thenReturn(publicSelect);
        return result;
    }

    @Test void auditWriterTraceMatchesEveryTableAndApprovedRuntimeRights() throws Exception {
        var rows = lines("v18-audit-writers.tsv");
        assertThat(rows).hasSize(19);
        Set<String> tables = new HashSet<>();
        var loader = getClass().getClassLoader();
        for (String line : rows) {
            String[] f = line.split("\\t", -1);
            assertThat(f).hasSize(6);
            assertThat(tables.add(f[0])).isTrue();
            assertThat(f[1]).isIn("MUTABLE", "APPEND_ONLY", "HISTORICAL_NO_WRITER", "AUTOMATIC");
            var rights = com.mnk.identipatia.provisioning.PrivilegePlan.TABLE_RIGHTS.get(f[0]);
            assertThat(rights).isNotNull();
            for (char operation : new char[]{'I', 'U', 'D'}) {
                var right = switch (operation) {
                    case 'I' -> com.mnk.identipatia.provisioning.PrivilegePlan.Right.INSERT;
                    case 'U' -> com.mnk.identipatia.provisioning.PrivilegePlan.Right.UPDATE;
                    default -> com.mnk.identipatia.provisioning.PrivilegePlan.Right.DELETE;
                };
                if (f[2].indexOf(operation) >= 0) assertThat(rights).contains(right);
            }
            if (f[1].equals("HISTORICAL_NO_WRITER")) {
                assertThat(f[2]).isEqualTo("-");
                assertThat(f[3]).isEqualTo("-");
                assertThat(f[4]).isEqualTo("-");
            } else {
                if (f[1].equals("APPEND_ONLY")) assertThat(f[2]).isEqualTo("I");
                assertThat(f[3]).isNotEqualTo("-");
                for (String writer : f[3].split(";")) Class.forName(writer, false, loader);
                assertThat(f[4]).isNotBlank();
            }
            Class.forName(testClass(f[5]), false, loader);
        }
        assertThat(tables).containsExactlyInAnyOrderElementsOf(
                com.mnk.identipatia.provisioning.SchemaContract.TABLES);
    }

    private static String testClass(String simpleName) {
        return switch (simpleName) {
            case "IdentipatIaApplicationTests", "StandardSessionIntegrationTest" ->
                    "com.mnk.identipatia." + simpleName;
            case "PersistentConsentIntegrationTest" ->
                    "com.mnk.identipatia.legal." + simpleName;
            case "GuidanceIntegrationTest", "GuidanceViewIntegrationTest" ->
                    "com.mnk.identipatia.guidance." + simpleName;
            case "ReportingIntegrationTest" ->
                    "com.mnk.identipatia.reporting." + simpleName;
            case "AnalysisIdempotencyServiceIntegrationTest" ->
                    "com.mnk.identipatia.analysis.service." + simpleName;
            default -> "com.mnk.identipatia.analysis." + simpleName;
        };
    }

    private List<String> lines(String name) throws Exception {
        try (var resource = getClass().getClassLoader()
                .getResourceAsStream("provisioning/e/" + name)) {
            assertThat(resource).isNotNull();
            return Arrays.stream(new String(resource.readAllBytes(), StandardCharsets.UTF_8)
                    .split("\\R")).filter(line -> !line.isBlank()).toList();
        }
    }
}
