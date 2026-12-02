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

import java.util.List;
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
import org.keycloak.representations.IDToken;
import org.keycloak.utils.RoleResolveUtil;

public final class MasterTokenRoleFilter extends AbstractOIDCProtocolMapper
    implements OIDCAccessTokenMapper, TokenIntrospectionTokenMapper {

    public static final String PROVIDER_ID = "openremote-master-token-role-filter";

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

        // Audience Resolve and the client-role mapper share these per-client resolved roles.
        var resolvedRoles = RoleResolveUtil.getAllResolvedClientRoles(session, clientSession);
        if (!resolvedRoles.isEmpty()) {
            session.realms().getRealmsStream()
                .map(RealmModel::getMasterAdminClient)
                .filter(Objects::nonNull)
                .map(ClientModel::getClientId)
                .forEach(resolvedRoles::remove);
        }
    }
}
