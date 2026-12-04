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
import org.keycloak.models.ClientSessionContext;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.ProtocolMapperModel;
import org.keycloak.models.UserSessionModel;
import org.keycloak.protocol.oidc.mappers.AbstractOIDCProtocolMapper;
import org.keycloak.protocol.oidc.mappers.OIDCAccessTokenMapper;
import org.keycloak.protocol.oidc.mappers.TokenIntrospectionTokenMapper;
import org.keycloak.provider.ProviderConfigProperty;
import org.keycloak.representations.AccessToken;

/**
 * Restores the resolved client roles temporarily removed by {@link MasterTokenRoleFilter}.
 *
 * <p>The filter temporarily removes realm-management roles from Keycloak's shared role cache
 * so the stock mappers omit those roles and their derived audiences from the access token or
 * introspection response. During login, Keycloak can then use that same cache to build the ID
 * token. If the client is configured to include roles in its ID token, those management roles
 * would also be missing.
 *
 * <p>This mapper runs after the access-token or introspection claims have been populated.
 * It puts the removed roles back into the cache before the ID-token mappers can read it.
 * The claims already written to the access token or introspection response stay compact.
 */
public final class MasterTokenRoleRestorer extends AbstractOIDCProtocolMapper
    implements OIDCAccessTokenMapper, TokenIntrospectionTokenMapper {

    public static final String PROVIDER_ID = "openremote-master-token-role-restorer";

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
        return "OpenRemote master token role restorer";
    }

    @Override
    public String getHelpText() {
        return "Restore the roles temporarily hidden while issuing a master OpenRemote access token or introspection response.";
    }

    @Override
    public List<ProviderConfigProperty> getConfigProperties() {
        return List.of();
    }

    @Override
    public int getPriority() {
        // Restore the shared role cache after claim mapping, before any ID token is generated.
        return Integer.MAX_VALUE;
    }

    @Override
    public AccessToken transformAccessToken(AccessToken token, ProtocolMapperModel mapper, KeycloakSession session,
                                            UserSessionModel userSession, ClientSessionContext clientSession) {
        return MasterTokenRoleFilter.restore(token, clientSession);
    }

    @Override
    public AccessToken transformIntrospectionToken(AccessToken token, ProtocolMapperModel mapper, KeycloakSession session,
                                                   UserSessionModel userSession, ClientSessionContext clientSession) {
        return MasterTokenRoleFilter.restore(token, clientSession);
    }
}
