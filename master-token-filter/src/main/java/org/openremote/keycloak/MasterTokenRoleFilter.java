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

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.keycloak.models.ClientModel;
import org.keycloak.models.ClientSessionContext;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.ProtocolMapperModel;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserSessionModel;
import org.keycloak.protocol.ProtocolMapperUtils;
import org.keycloak.protocol.oidc.mappers.AbstractOIDCProtocolMapper;
import org.keycloak.protocol.oidc.mappers.OIDCAccessTokenMapper;
import org.keycloak.protocol.oidc.mappers.TokenIntrospectionTokenMapper;
import org.keycloak.provider.ProviderConfigProperty;
import org.keycloak.representations.AccessToken;
import org.keycloak.representations.IDToken;
import org.keycloak.utils.RoleResolveUtil;

/**
 * Keeps access tokens and introspection responses for the {@code openremote} client in the
 * {@code master} realm from growing as realms are added.
 *
 * <p>After Keycloak applies role transformations, this mapper temporarily removes the resolved
 * roles for each realm's management client. The stock client-role and audience mappers then
 * build their claims from the remaining roles, preserving application roles and explicitly
 * configured audiences.
 *
 * <p>Filtering requires {@link MasterTokenRoleRestorer} to be active for the same client so the
 * shared role cache can be restored before Keycloak generates an ID token.
 */
public final class MasterTokenRoleFilter extends AbstractOIDCProtocolMapper
    implements OIDCAccessTokenMapper, TokenIntrospectionTokenMapper {

    public static final String PROVIDER_ID = "openremote-master-token-role-filter";

    private static final String REMOVED_ROLES = MasterTokenRoleFilter.class.getName() + ".removedRoles";

    @Override
    public String getId() {
        return PROVIDER_ID;
    }

    @Override
    public String getDisplayCategory() {
        return TOKEN_MAPPER_CATEGORY;
    }

    @Override
    public String getDisplayType() {
        return "OpenRemote master token role filter";
    }

    @Override
    public String getHelpText() {
        return "Exclude Keycloak realm management client roles from master OpenRemote tokens.";
    }

    @Override
    public List<ProviderConfigProperty> getConfigProperties() {
        return List.of();
    }

    @Override
    public int getPriority() {
        // Run after role transformations and before Keycloak derives the audience and role claims.
        return ProtocolMapperUtils.PRIORITY_AUDIENCE_RESOLVE_MAPPER - 1;
    }

    @Override
    protected void setClaim(IDToken token, ProtocolMapperModel mapper, UserSessionModel userSession,
                            KeycloakSession session, ClientSessionContext clientSession) {
        ClientModel client = clientSession.getClientSession().getClient();
        RealmModel realm = client.getRealm();
        if (!"master".equals(realm.getName()) || !"openremote".equals(client.getClientId())) {
            return;
        }

        // Only filter when the companion mapper will restore the roles in this pass.
        try (var mappers = clientSession.getProtocolMappersStream()) {
            if (mappers.noneMatch(model -> MasterTokenRoleRestorer.PROVIDER_ID.equals(model.getProtocolMapper()))) {
                return;
            }
        }

        var resolvedRoles = RoleResolveUtil.getAllResolvedClientRoles(session, clientSession);
        if (resolvedRoles.isEmpty() || clientSession.getAttribute(REMOVED_ROLES, RemovedRoles.class) != null) {
            return;
        }

        Map<String, AccessToken.Access> removedRoles = new HashMap<>();
        try (var realms = session.realms().getRealmsStream()) {
            realms.map(RealmModel::getMasterAdminClient)
                .filter(Objects::nonNull)
                .map(ClientModel::getClientId)
                .filter(resolvedRoles::containsKey)
                .forEach(clientId -> removedRoles.put(clientId, resolvedRoles.get(clientId)));
        }
        if (!removedRoles.isEmpty()) {
            clientSession.setAttribute(REMOVED_ROLES, new RemovedRoles(resolvedRoles, removedRoles));
            removedRoles.keySet().forEach(resolvedRoles::remove);
        }
    }

    static AccessToken restore(AccessToken token, ClientSessionContext clientSession) {
        var removed = clientSession.getAttribute(REMOVED_ROLES, RemovedRoles.class);
        if (removed != null) {
            removed.roles().forEach(removed.resolvedRoles()::putIfAbsent);
            clientSession.setAttribute(REMOVED_ROLES, null);
        }
        return token;
    }

    private record RemovedRoles(Map<String, AccessToken.Access> resolvedRoles,
                                Map<String, AccessToken.Access> roles) {
    }
}
