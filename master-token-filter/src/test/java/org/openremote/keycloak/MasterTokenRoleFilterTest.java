/*
 * Copyright 2016, OpenRemote Inc.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package org.openremote.keycloak;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.keycloak.models.AuthenticatedClientSessionModel;
import org.keycloak.models.ClientModel;
import org.keycloak.models.ClientSessionContext;
import org.keycloak.models.KeycloakContext;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.ProtocolMapperModel;
import org.keycloak.models.RealmModel;
import org.keycloak.models.RealmProvider;
import org.keycloak.models.UserSessionModel;
import org.keycloak.protocol.ProtocolMapperUtils;
import org.keycloak.protocol.oidc.mappers.AudienceResolveProtocolMapper;
import org.keycloak.representations.AccessToken;

class MasterTokenRoleFilterTest {

    private final MasterTokenRoleFilter filter = new MasterTokenRoleFilter();
    private final AccessToken resolvedRoles = new AccessToken();
    private final KeycloakSession session = mock(KeycloakSession.class);
    private final ClientSessionContext clientSession = mock(ClientSessionContext.class);
    private final UserSessionModel userSession = mock(UserSessionModel.class);
    private final RealmModel realm = mock(RealmModel.class);
    private final ClientModel client = mock(ClientModel.class);
    private final ProtocolMapperModel config = new ProtocolMapperModel();

    @BeforeEach
    void setUp() {
        var authenticatedClient = mock(AuthenticatedClientSessionModel.class);
        when(clientSession.getClientSession()).thenReturn(authenticatedClient);
        when(authenticatedClient.getClient()).thenReturn(client);
        when(authenticatedClient.getUserSession()).thenReturn(userSession);
        when(userSession.getId()).thenReturn("session-id");
        when(client.getId()).thenReturn("client-id");
        when(client.getClientId()).thenReturn("openremote");
        when(client.getRealm()).thenReturn(realm);
        when(realm.getName()).thenReturn("master");

        var context = mock(KeycloakContext.class);
        when(session.getContext()).thenReturn(context);
        when(context.getClient()).thenReturn(client);
        when(session.getAttribute(anyString(), eq(AccessToken.class))).thenReturn(resolvedRoles);
        config.setConfig(Map.of("access.token.claim", "true", "introspection.token.claim", "true"));
    }

    @Test
    void filtersOnlyManagementClientsBeforeAudienceResolution() {
        managedClients("master-realm", "tenant-management");
        resolvedRoles.addAccess("master-realm").addRole("manage-realm");
        resolvedRoles.addAccess("tenant-management").addRole("manage-users");
        resolvedRoles.addAccess("reports-realm").addRole("viewer");
        resolvedRoles.addAccess("openremote").addRole("read:assets");
        resolvedRoles.addAccess("account").addRole("view-profile");
        var realmAccess = new AccessToken.Access();
        realmAccess.addRole("admin");
        resolvedRoles.setRealmAccess(realmAccess);

        var token = new AccessToken();
        filter.transformAccessToken(token, config, session, userSession, clientSession);
        var audienceMapper = new AudienceResolveProtocolMapper();
        audienceMapper.transformAccessToken(token,
            AudienceResolveProtocolMapper.createClaimMapper("audience", true, true),
            session, userSession, clientSession);

        assertEquals(Set.of("reports-realm", "openremote", "account"), resolvedRoles.getResourceAccess().keySet());
        assertEquals(Set.of("viewer"), resolvedRoles.getResourceAccess("reports-realm").getRoles());
        assertEquals(Set.of("admin"), resolvedRoles.getRealmAccess().getRoles());
        assertEquals(Set.of("reports-realm", "account"), Set.of(token.getAudience()));
        assertTrue(filter.getPriority() > ProtocolMapperUtils.PRIORITY_HARDCODED_ROLE_MAPPER);
        assertTrue(filter.getPriority() < audienceMapper.getPriority());
    }

    @Test
    void filtersManagementRolesDuringIntrospection() {
        managedClients("tenant-management");
        resolvedRoles.addAccess("tenant-management").addRole("manage-users");
        resolvedRoles.addAccess("reports").addRole("viewer");

        filter.transformIntrospectionToken(new AccessToken(), config, session, userSession, clientSession);

        assertEquals(Set.of("reports"), resolvedRoles.getResourceAccess().keySet());
    }

    @Test
    void leavesAnotherClientInMasterUntouched() {
        when(client.getClientId()).thenReturn("admin-cli");
        assertManagementRoleUntouched();
    }

    @Test
    void leavesOpenRemoteInAnotherRealmUntouched() {
        when(realm.getName()).thenReturn("tenant");
        assertManagementRoleUntouched();
    }

    @Test
    void skipsRealmLookupWhenNoClientRolesAreResolved() {
        filter.transformAccessToken(new AccessToken(), config, session, userSession, clientSession);

        assertTrue(resolvedRoles.getResourceAccess().isEmpty());
        verify(session, never()).realms();
    }

    private void assertManagementRoleUntouched() {
        resolvedRoles.addAccess("tenant-management").addRole("manage-users");

        filter.transformAccessToken(new AccessToken(), config, session, userSession, clientSession);

        assertEquals(Set.of("manage-users"), resolvedRoles.getResourceAccess("tenant-management").getRoles());
        verify(session, never()).realms();
    }

    private void managedClients(String... clientIds) {
        var realmProvider = mock(RealmProvider.class);
        when(session.realms()).thenReturn(realmProvider);
        var managedRealms = Stream.of(clientIds).map(clientId -> {
            var managedRealm = mock(RealmModel.class);
            var managementClient = mock(ClientModel.class);
            when(managedRealm.getMasterAdminClient()).thenReturn(managementClient);
            when(managementClient.getClientId()).thenReturn(clientId);
            return managedRealm;
        }).toList();
        var realmWithoutManagementClient = mock(RealmModel.class);
        when(realmProvider.getRealmsStream())
            .thenAnswer(ignored -> Stream.concat(managedRealms.stream(), Stream.of(realmWithoutManagementClient)));
    }
}
