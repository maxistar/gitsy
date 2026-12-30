require "minitest/autorun"
require_relative "lib/play_release"

class PlayReleaseTest < Minitest::Test
  Release = Struct.new(:version_codes, :status)
  Track = Struct.new(:releases)

  def test_only_submitted_statuses_with_matching_version_pass
    %w[completed inProgress halted].each do |status|
      assert PlayRelease.submitted?(Track.new([Release.new(["14"], status)]), 14)
    end
    refute PlayRelease.submitted?(Track.new([Release.new(["14"], "draft")]), 14)
    refute PlayRelease.submitted?(Track.new([Release.new(["15"], "completed")]), 14)
    refute PlayRelease.submitted?(nil, 14)
  end
end
