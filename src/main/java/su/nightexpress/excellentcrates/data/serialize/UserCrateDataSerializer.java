package su.nightexpress.excellentcrates.data.serialize;

import com.google.gson.*;
import su.nightexpress.excellentcrates.data.crate.UserCrateData;

import java.lang.reflect.Type;
import su.nightexpress.excellentcrates.opening.InterruptedOpening;
import java.util.Optional;

public class UserCrateDataSerializer implements JsonSerializer<UserCrateData>, JsonDeserializer<UserCrateData> {

    @Override
    public UserCrateData deserialize(JsonElement json, Type typeOfT, JsonDeserializationContext context) throws JsonParseException {
        JsonObject object = json.getAsJsonObject();

        long openCooldown = object.get("openCooldown").getAsLong();
        int openingStreak = Optional.ofNullable(object.get("openingStreak")).map(JsonElement::getAsInt).orElse(openCooldown != 0 ? 1 : 0);
        int openings = object.get("openings").getAsInt();
        int milestones = object.get("milestones").getAsInt();

        UserCrateData data = new UserCrateData(openCooldown, openingStreak, openings, milestones);
        if (object.has("pendingRefunds")) {
            for (JsonElement row : object.getAsJsonArray("pendingRefunds")) {
                data.addRefund(context.deserialize(row, InterruptedOpening.class));
            }
        }
        return data;
    }

    @Override
    public JsonElement serialize(UserCrateData data, Type typeOfSrc, JsonSerializationContext context) {
        JsonObject object = new JsonObject();

        object.addProperty("openCooldown", data.getCooldownTimestamp());
        object.addProperty("openingStreak", data.getOpeningStreak());
        object.addProperty("openings", data.getOpenings());
        object.addProperty("milestones", data.getMilestone());

        var refunds = data.refunds();
        if (!refunds.isEmpty()) object.add("pendingRefunds", context.serialize(refunds));
        return object;
    }
}
