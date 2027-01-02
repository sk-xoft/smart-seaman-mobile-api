package com.seaman.validate;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import com.seaman.constant.AppStatus;
import com.seaman.exception.BusinessException;

public class StringOnlyDeserializer extends ValueDeserializer<String> {

    @Override
    public String deserialize(JsonParser jsonParser, DeserializationContext deserializationContext) {

        if("".equalsIgnoreCase(jsonParser.getValueAsString())) {
            throw new BusinessException(AppStatus.ATTRIBUTE_IS_REQUIRE, jsonParser.getValueAsString());
        } else if (!JsonToken.VALUE_STRING.equals(jsonParser.currentToken())) {
            throw new BusinessException(AppStatus.ATTRIBUTE_IS_REQUIRE, jsonParser.getValueAsString());
        } else {
            return jsonParser.getValueAsString();
        }
    }
}
