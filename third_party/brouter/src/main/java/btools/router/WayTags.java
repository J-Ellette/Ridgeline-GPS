/*
 * Added for Ridgeline GPS (Session 16B); not part of BRouter. MIT licence, like the rest of this module.
 */
package btools.router;

/**
 * The OSM tags of the way each node of a found track was reached along, as BRouter's detail run records
 * them ("highway=path sac_scale=alpine_hiking ..."). MessageData is package-private, so this reads it here.
 */
public final class WayTags {
  private WayTags() {
  }

  /** One entry per track node: the tags of the way leading to it, or null (the first node, or none recorded). */
  public static String[] of(OsmTrack track) {
    String[] out = new String[track.nodes.size()];
    for (int i = 0; i < out.length; i++) {
      OsmPathElement n = track.nodes.get(i);
      out[i] = n.message == null ? null : n.message.wayKeyValues;
    }
    return out;
  }
}
