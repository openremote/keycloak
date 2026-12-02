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
package org.openremote.keycloak

import org.keycloak.models.AuthenticatedClientSessionModel
import org.keycloak.models.ClientModel
import org.keycloak.models.ClientSessionContext
import org.keycloak.models.KeycloakContext
import org.keycloak.models.KeycloakSession
import org.keycloak.models.ProtocolMapperModel
import org.keycloak.models.RealmModel
import org.keycloak.models.RealmProvider
import org.keycloak.models.UserSessionModel
import org.keycloak.protocol.ProtocolMapperUtils
import org.keycloak.protocol.oidc.mappers.AudienceResolveProtocolMapper
import org.keycloak.representations.AccessToken
import spock.lang.Specification

import java.util.stream.Stream

class MasterTokenRoleFilterTest extends Specification {

    MasterTokenRoleFilter filter = new MasterTokenRoleFilter()
    AccessToken resolvedRoles = new AccessToken()
    KeycloakSession session = Mock()
    ClientSessionContext clientSession = Stub()
    UserSessionModel userSession = Stub()
    RealmModel realm = Stub()
    ClientModel client = Stub()
    ProtocolMapperModel config = new ProtocolMapperModel()

    def setup() {
        def authenticatedClient = Stub(AuthenticatedClientSessionModel)
        clientSession.getClientSession() >> authenticatedClient
        authenticatedClient.getClient() >> client
        authenticatedClient.getUserSession() >> userSession
        userSession.getId() >> "session-id"
        client.getId() >> "client-id"
        client.getRealm() >> realm

        def context = Stub(KeycloakContext)
        session.getContext() >> context
        context.getClient() >> client
        session.getAttribute(_ as String, AccessToken) >> resolvedRoles
        config.setConfig(["access.token.claim": "true", "introspection.token.claim": "true"])
    }

    def "filters only management clients before audience resolution"() {
        given:
        client.getClientId() >> "openremote"
        realm.getName() >> "master"
        managedClients("master-realm", "tenant-management")
        resolvedRoles.addAccess("master-realm").addRole("manage-realm")
        resolvedRoles.addAccess("tenant-management").addRole("manage-users")
        resolvedRoles.addAccess("reports-realm").addRole("viewer")
        resolvedRoles.addAccess("openremote").addRole("read:assets")
        resolvedRoles.addAccess("account").addRole("view-profile")
        def realmAccess = new AccessToken.Access()
        realmAccess.addRole("admin")
        resolvedRoles.setRealmAccess(realmAccess)
        def token = new AccessToken()
        def audienceMapper = new AudienceResolveProtocolMapper()

        when:
        filter.transformAccessToken(token, config, session, userSession, clientSession)
        audienceMapper.transformAccessToken(token,
                AudienceResolveProtocolMapper.createClaimMapper("audience", true, true),
                session, userSession, clientSession)

        then:
        resolvedRoles.resourceAccess.keySet() == ["reports-realm", "openremote", "account"] as Set
        resolvedRoles.getResourceAccess("reports-realm").roles == ["viewer"] as Set
        resolvedRoles.realmAccess.roles == ["admin"] as Set
        token.audience.toSet() == ["reports-realm", "account"] as Set
        filter.priority > ProtocolMapperUtils.PRIORITY_HARDCODED_ROLE_MAPPER
        filter.priority < audienceMapper.priority
    }

    def "filters management roles during introspection"() {
        given:
        client.getClientId() >> "openremote"
        realm.getName() >> "master"
        managedClients("tenant-management")
        resolvedRoles.addAccess("tenant-management").addRole("manage-users")
        resolvedRoles.addAccess("reports").addRole("viewer")

        when:
        filter.transformIntrospectionToken(new AccessToken(), config, session, userSession, clientSession)

        then:
        resolvedRoles.resourceAccess.keySet() == ["reports"] as Set
    }

    def "leaves management roles untouched for #clientId in #realmName"() {
        given:
        client.getClientId() >> clientId
        realm.getName() >> realmName
        resolvedRoles.addAccess("tenant-management").addRole("manage-users")

        when:
        filter.transformAccessToken(new AccessToken(), config, session, userSession, clientSession)

        then:
        resolvedRoles.getResourceAccess("tenant-management").roles == ["manage-users"] as Set
        0 * session.realms()

        where:
        clientId     | realmName
        "admin-cli"  | "master"
        "openremote" | "tenant"
    }

    def "skips realm lookup when no client roles are resolved"() {
        given:
        client.getClientId() >> "openremote"
        realm.getName() >> "master"

        when:
        filter.transformAccessToken(new AccessToken(), config, session, userSession, clientSession)

        then:
        resolvedRoles.resourceAccess.isEmpty()
        0 * session.realms()
    }

    private void managedClients(String... clientIds) {
        def realmProvider = Stub(RealmProvider)
        session.realms() >> realmProvider
        def managedRealms = clientIds.collect { clientId ->
            def managedRealm = Stub(RealmModel)
            def managementClient = Stub(ClientModel)
            managedRealm.getMasterAdminClient() >> managementClient
            managementClient.getClientId() >> clientId
            managedRealm
        }
        def realmWithoutManagementClient = Stub(RealmModel)
        realmWithoutManagementClient.getMasterAdminClient() >> null
        realmProvider.getRealmsStream() >> { Stream.concat(managedRealms.stream(), Stream.of(realmWithoutManagementClient)) }
    }
}
