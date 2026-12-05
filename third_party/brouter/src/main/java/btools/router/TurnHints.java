/*
 * Added for Ridgeline GPS (Session 20B); not part of BRouter. MIT licence, like the rest of this module.
 */
package btools.router;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The turn instructions BRouter works out for a found track (its voice hints), with the tags of the way
 * taken and of the ways not taken at each junction. VoiceHint's fields are package-private, so this reads
 * them here. The track must have been routed with turn instructions on (RoutingContext.turnInstructionMode).
 */
public final class TurnHints {
  private TurnHints() {
  }

  /** One junction on the track. */
  public static final class Hint {
    /** The track node the junction is at. */
    public final int indexInTrack;
    /** BRouter's command (VoiceHint.C, TL, KL, ...). */
    public final int command;
    /** Tags of the way taken from the junction, or null. */
    public final String chosenTags;
    /** Tags and turn angles (degrees, negative to the left) of the other ways from the junction. */
    public final List<String> alternativeTags;
    public final List<Float> alternativeAngles;

    Hint(int indexInTrack, int command, String chosenTags, List<String> alternativeTags, List<Float> alternativeAngles) {
      this.indexInTrack = indexInTrack;
      this.command = command;
      this.chosenTags = chosenTags;
      this.alternativeTags = alternativeTags;
      this.alternativeAngles = alternativeAngles;
    }
  }

  public static List<Hint> of(OsmTrack track) {
    if (track.voiceHints == null || track.voiceHints.list == null) {
      return Collections.emptyList();
    }
    List<Hint> out = new ArrayList<>();
    for (VoiceHint h : track.voiceHints.list) {
      List<String> tags = new ArrayList<>();
      List<Float> angles = new ArrayList<>();
      if (h.badWays != null) {
        for (MessageData bad : h.badWays) {
          if (bad == null) {
            continue;
          }
          tags.add(bad.wayKeyValues);
          angles.add(bad.turnangle);
        }
      }
      String chosen = h.goodWay == null ? null : h.goodWay.wayKeyValues;
      out.add(new Hint(h.indexInTrack, h.cmd, chosen, tags, angles));
    }
    return out;
  }
}
